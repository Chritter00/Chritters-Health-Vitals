# 02 — Data Models, Room Databases & Preferences

## 1. Mobile Room Database (`AppRoomDatabase`)

- **File**: `app/src/main/java/com/chritter/healthvitals/data/GdhGlucoseDatabase.kt` + `HealthLogSyncOutbox.kt`
- **Database**: `gdh_glucose.db`, `version = 5`, `exportSchema = false`, `.addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).fallbackToDestructiveMigration()`.
- **Migrations**: `1->2` recreates `glucose_readings` with `is_gdh DEFAULT 1` + `idx_timestamp`; `2->3` creates `healthlog_sync_outbox`; `3->4` creates `device_status_intervals`; `4->5` creates `stress_readings`.

### Table 1: `glucose_readings` (`GdhGlucoseEntity`, `GdhGlucoseDao`)
- `minute_bucket` (`INTEGER PK`): `normalizedMs / 60_000L` (1-min deduplication bucket; `normalizedMs = timeMs - (timeMs % 60_000L)`)
- `timestamp_ms` (`INTEGER`, indexed `idx_timestamp`)
- `mgdl` (`REAL`): valid range enforced in DAO queries `mgdl >= 20.0 AND mgdl <= 600.0`
- `is_gdh` (`INTEGER DEFAULT 1`): `1` for GDH/xDrip broadcast, `0` for Nightscout backfill
- **DAO methods**: `observeAllEntities()` (`Flow`), `observeSinceEntities(cutoffMs)` (`Flow`), `loadAllEntities()`, `loadSinceEntities(cutoffMs)`, `insertOrUpdateEntities(REPLACE)`, `insertEntitiesIgnore(IGNORE): List<Long>`, `pruneOldReadings(cutoffMs)` (prunes `< now - 90d` on insert).

### Table 2: `healthlog_sync_outbox` (`HealthLogSyncOutboxEntity`, `HealthLogSyncOutboxDao`)
- `client_entry_id` (`TEXT PK`): SHA-256 of `"$metricType-$timeMs-$secondaryKey"` or deterministic prefix (e.g. `hc_hr_...`, `heart_...`, `steps_...`)
- `metric_type` (`TEXT`), `timestamp_ms` (`INTEGER`, indexed `idx_outbox_timestamp`), `payload_json` (`TEXT`)
- `sync_status` (`TEXT`, indexed `idx_sync_status`): `PENDING`, `SYNCED`, `FAILED` (`HealthLogSyncStatus`)
- `last_synced_at_ms` (`INTEGER nullable`), `retry_count` (`INTEGER DEFAULT 0`), `error_message` (`TEXT nullable`)
- **Validation Gate**: `enqueueIgnore` & `insertOrUpdate` filter via `isValidHealthLogMetricType(metricType)`: rejects local-only metrics (`ENERGY_SCORE`, `STRESS_Z_SCORE`, `DEVICE_CHARGING`, `DEVICE_OFF_WRIST`) and enforces `VALID_HEALTHLOG_METRIC_TYPES` allowlist.
- **DAO methods**: `enqueueIgnore(entities)`, `insertOrUpdate(entities)`, `getPendingEntries(limit = 100)`, `getPendingCount()`, `getFailedCount()`, `getSyncedCount()`, `getLastSyncedAtMs()`, `markSynced(ids, syncedAtMs)`, `markFailed(id, errorMsg)`, `resetFailedToPending()`, `deleteLocalOnlyMetrics()`, `deleteUnsupportedDeviceTelemetry()`, `pruneOldSynced(cutoffMs)` (`30d` retention), `observeRecentOutbox()` (`LIMIT 50`).

### Table 3: `device_status_intervals` (`DeviceStatusIntervalEntity`, `DeviceStatusIntervalDao`)
- `id` (`INTEGER PK AUTOINCREMENT`), `start_time_ms` (`INTEGER`, indexed `idx_status_start`), `end_time_ms` (`INTEGER nullable`, `NULL` = active), `reason` (`TEXT`: `"CHARGING"` or `"OFF_WRIST"`).
- **DAO methods**: `observeIntervalsSince(cutoffMs)`, `loadIntervalsSince(cutoffMs)`, `getActiveInterval()`, `insertInterval()`, `closeInterval(id, endTimeMs)`, `closeAllActiveIntervals(endTimeMs)`, `pruneOldIntervals(cutoffMs)` (`48h` retention).

### Table 4: `stress_readings` (`StressReadingEntity`, `StressReadingDao`)
- `timestamp_ms` (`INTEGER PK`, indexed `idx_stress_timestamp`), `hr` (`REAL`), `rmssd_ms` (`INTEGER`), `ln_rmssd` (`REAL`), `z_hrv` (`REAL`), `z_hr` (`REAL`), `z_stress` (`REAL`), `stress_score` (`INTEGER`), `is_on_wrist` (`INTEGER DEFAULT 1`), `is_charging` (`INTEGER DEFAULT 0`), `is_awake_resting` (`INTEGER DEFAULT 1`).
- **DAO methods**: `observeReadingsSince(cutoffMs)`, `loadReadingsSince(cutoffMs)`, `loadCleanAwakeRestingSince(cutoffMs)` (`is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0`), `insertOrUpdate`, `insertOrUpdateAll`, `pruneOldReadings(cutoffMs)` (`14d` retention on phone), `loadAll()`.

## 2. Wear OS Room Database (`WatchAppRoomDatabase`)

- **File**: `chrittershealthvitals/src/main/java/com/chritter/healthvitals/data/WatchStressDatabase.kt`
- **Database**: `watch_stress.db`, `version = 1`, `exportSchema = false`.
- **Table**: `watch_stress_readings` (`WatchStressReadingEntity`, index `idx_watch_stress_timestamp`) — identical 11 columns to `stress_readings`. Pruned to `90d` on insert; queried for `14d` clean awake-resting baseline every `6h`.

## 3. DataStore & SharedPreferences Schemas

### `UserProfileRepository` (`DataStore<Preferences>` `"user_profile_prefs"`)
- `birth_date_ms` (`Long?`), `medical_conditions` (`Set<String>`), `custom_conditions` (`String`), `medications_notes` (`String`)
- `work_days` (`Set<String>`, default `{"1","2","3","4","5"}`), `shift_start_minutes` (`Int`, default `540`), `shift_end_minutes` (`Int`, default `1020`)
- `nicotine_frequency`, `cannabis_frequency`, `alcohol_frequency` (`SubstanceFrequency`: `NONE`, `OCCASIONAL`, `DAILY`)
- `nicotine_used_24h`, `cannabis_used_24h`, `alcohol_used_24h` (`Boolean`, default `false`).

### `AppPrefs` (`SharedPreferences` `"vitals_prefs"`)
- **Theme & Display**: `accent_color_index` (`0`: Emerald `0xFF34C759`, `1`: Purple `0xFF7C4DFF`, `2`: Amber `0xFFFCC01E`, `3`: Blue `0xFF2196F3`), `show_sync_timestamps` (`false`), `compact_card_density` (`false`), `use_imperial` (`true`).
- **Glucose & Chart Timelines**: `glucose_urgent_low` (`60f`), `glucose_low` (`70f`), `glucose_high` (`180f`), `glucose_very_high` (`250f`), `graph_max_glucose` (`250f`), `tir_timeframe_hours` (`24` -> normalized via `AnalyticsWindow.fromHours` to `7d=168`), `widget_glucose_timeline_hours` (`24`), `live_stress_timeline_hours` (`6`), `skin_temp_timeline_hours` (`6`), `cgm_sensor_start_time_ms` (`0L`), `cgm_sensor_serial` (`String?`).
- **Goals**: `step_goal` (`5000`), `sleep_target_minutes` (`450`), `weight_goal_lbs` (`245.0f`).
- **Alerts & Reminders**: `urgent_low_alert_enabled` (`true`), `urgent_low_threshold_mgdl` (`65`, `50..80`), `high_alert_enabled` (`true`), `high_threshold_mgdl` (`250`, `160..350`), `alert_snooze_duration_minutes` (`30`), `urgent_low_snoozed_until_millis` (`0L`), `high_snoozed_until_millis` (`0L`), `abnormal_hr_alert_enabled` (`true`), `hr_high_threshold_bpm` (`130`), `hr_low_threshold_bpm` (`50`), `daily_streak_reminder_enabled` (`true`), `weight_reminder_enabled` (`true`), `weight_reminder_threshold_days` (`3`, `1..14`), `weight_reminder_hour` (`8`), `weight_reminder_minute` (`30`), `weight_reminder_last_notified_date` (`""`), `quiet_hours_start_minutes` (`1320`), `quiet_hours_end_minutes` (`420`).
- **Sync & Integrations**: `fg_service_enabled` (`true`), `sync_interval_minutes` (`15`), `wrist_on_auto_sync_enabled` (`true`), `skin_temp_baseline_recalibrated_at_ms` (`0L`), `last_hc_fetch_time_ms` (`0L`), `is_hc_hr_baseline_backfilled` (`false`), `nightscout_url` (`""`), `nightscout_token` (`""`), `last_nightscout_sync_ms` (`0L`), `healthlog_enabled` (`false`), `healthlog_daily_sync_enabled` (`false`), `healthlog_daily_sync_hour` (`2`), `healthlog_daily_sync_minute` (`0`), `healthlog_base_url` (`""`), `healthlog_api_token` (`""`), `last_healthlog_sync_ms` (`0L`).
- **AI & Dashboard Cards**: `ai_model_filename` (`""`), `cached_ai_report_summary`, `cached_ai_report_good_json`, `cached_ai_report_improve_json`, `cached_ai_report_model_name`, `cached_ai_report_updated_at_ms` (`0L`), `card_order_v1` (CSV of `DashboardCardId`), `disabled_card_ids_v1` (`Set<String>`).

### `SnapshotStore` & `WatchVitalsRepository` Prefs
- `SnapshotStore` (`"vitals_snapshot"`, key `"snapshot"`): Gson-serialized `VitalsSnapshot`, trims `glucose.series` to last `48h` (max `2000` points) plus in-memory volatile cache.
- `WatchVitalsRepository` (`"watch_vitals_prefs"`): persists `last_watch_name` (default `"Galaxy Watch6 Classic"`), `last_valid_hr`, `last_updated_time`, `last_hrv_rmssd`, `last_stress_level` (`"Low"`), `last_is_stress_calibrating` (`true`), `last_stress_history`, `last_timestamped_stress_history` (24h JSON), `last_skin_temp`, `last_skin_temp_baseline`, `last_skin_temp_delta`, `last_skin_temp_status`, `last_skin_temp_history`, `last_skin_temp_updated_time`, `last_timestamped_skin_temp_history` (24h JSON), `last_wrist_on_time`, `last_is_charging`.

## 4. Core Domain Models (`HealthModels.kt`)

- `VitalsSnapshot(fetchedAtMs, glucose: GlucoseData?, heart: HeartRateData?, steps: StepsData?, sleep: SleepData?, spo2: Spo2Data?, calories: CaloriesData?, weight: WeightData?, notes: List<String>)`
- `GlucoseData.trendArrow()`: compares latest point to nearest point at `latest.timeMs - 15 * 60_000L` (`>= +18` `"↑↑"`, `>= +7` `"↗"`, `<= -18` `"↓↓"`, `<= -7` `"↘"`, else `"→"`).
- `TirStats` (`calculateTirStats`, 30s dedup window): `veryHigh` (`> veryHigh`), `high` (`> targetHigh`), `inRange` (`>= targetLow`), `low` (`>= urgentLow`), `urgentLow` (`< urgentLow`); `inRangePct = (100 - (pVH + pH + pL + pUL)).coerceAtLeast(0)`; `gmi = 3.31f + 0.02392f * avg`; `cvPct = round((stdDev / avg) * 100)`.
- `DashboardCardId`: `LIVE_STRESS`, `SKIN_TEMP`, `LIVE_DATA`, `BLOOD_GLUCOSE`, `GLUCOSE_ANALYTICS` (migrates legacy `"time_in_range"` / `"glucose_insights"`), `SLEEP_RECOVERY`, `HEART_RATE`, `ACTIVITY_MOVEMENT`, `WEIGHT_TREND`, `ENERGY_SCORE`.
