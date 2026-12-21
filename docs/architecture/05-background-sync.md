# 05 — Background Sync, Services, Schedulers & Alerts

## 1. Startup & Lifecycle Orchestration (`VitalsApp.kt`, `BootReceiver.kt`)

On `VitalsApp.onCreate()` (wrapped in `try/catch` for Android 12+ background start restrictions):
1. Creates notification channels (`GlucoseAlertManager`, `WeightReminderNotifier`).
2. Schedules `RefreshScheduler.schedulePeriodic` (15m), `MinuteRefreshScheduler.scheduleNext` (1m), `HealthLogSyncScheduler.scheduleOrCancel` (15m if enabled), `WeightReminderScheduler.scheduleOrCancel` (daily), and `HealthLogSyncWorker.scheduleDailySync` (daily at configured hour/min if enabled).
3. Starts `VitalsForegroundService` if `AppPrefs.fgServiceEnabled == true`.
- **Phone `BootReceiver`** (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_CHANGED`, `TIMEZONE_CHANGED`): re-schedules `RefreshScheduler`, `MinuteRefreshScheduler`, `WeightReminderScheduler`, and restarts `VitalsForegroundService` if enabled.

## 2. Foreground Services

### Mobile: `VitalsForegroundService`
- Channel `"vitals_foreground_channel"` (`IMPORTANCE_LOW`), notification ID `1001`, title `"Chritters Health Vitals Active"`, text `"Monitoring blood glucose and vitals"`, `FOREGROUND_SERVICE_TYPE_HEALTH` on API 34+, `START_STICKY`.
- Note: Vitals/widget refreshes are driven by `MinuteRefreshReceiver`, `RefreshWorker`, `GdhBroadcastReceiver`, and `WatchVitalsListenerService`; `VitalsForegroundService` keeps the app process alive for exact 1-minute widget & CGM updates.

### Wear OS: `SensorStreamService`
- Channel `"sensor_stream_channel"` (`IMPORTANCE_LOW`), notification ID `2001`, `FOREGROUND_SERVICE_TYPE_HEALTH`, `START_STICKY`.
- Protected by `ServiceWatchdogWorker` (`15m` periodic WorkManager, `sensor_stream_service_watchdog`, checks `ActivityManager.getRunningServices` foreground flag + `SensorStreamService.isRunning`), Wear `BootReceiver`, and `onTaskRemoved()` restart.
- Uses `PARTIAL_WAKE_LOCK` (`"HealthVitals::SensorStreamFlushLock"`, `2000ms` timeout) during DataLayer flushes.

## 3. WorkManager Schedules & Exact Alarms

| Component | Trigger / Interval | Constraints & Policy | Action |
|---|---|---|---|
| `RefreshWorker` (`vitals_periodic_refresh`) | Every `15 min` | None (`KEEP`) | Calls `WidgetUpdater.refreshAll(ctx)` |
| `MinuteRefreshReceiver` / `Scheduler` | Every `60_000 ms` (`AlarmManager` `setExactAndAllowWhileIdle` if `canScheduleExactAlarms`, else `setAndAllowWhileIdle`) | Reschedules self in `finally` (`8s` timeout) | Calls `WidgetUpdater.refreshAll` + `GlucoseAlertManager.evaluateLatestReading` |
| `HealthLogSyncWorker` (`healthlog_periodic_sync`) | Every `15 min` (when enabled) | `NetworkType.CONNECTED` (`KEEP`) | Purges unsupported telemetry, syncs outbox (`250` chunk); handles `429` retry via `OneTimeWorkRequest` |
| `HealthLogSyncWorker` (`healthlog_daily_scheduled_sync`) | Every `24 hours` at `healthLogDailySyncHour:Minute` (default `02:00`) | `NetworkType.CONNECTED` (`UPDATE`) | Same outbox sync |
| `HealthLogSyncWorker` (`healthlog_immediate_sync`) | One-time on new snapshot/GDH/Nightscout | `NetworkType.CONNECTED` (`REPLACE`) | Immediate outbox flush |
| `WeightReminderWorker` (`weight_reminder_daily`) | Every `24 hours` at `weightReminderHour:Minute` (default `08:30`) | None (`UPDATE`) | Checks `latestHealthConnectWeightTimeMs` vs `weightReminderThresholdDays` (`3d`) |
| `ServiceWatchdogWorker` (Wear) | Every `15 min` | `requiresBatteryNotLow = false` (`KEEP`) | Restarts `SensorStreamService` if dead |

### Screen-On Guard (`WidgetUpdater.refreshAll`)
- Checks `PowerManager.isInteractive` and `KeyguardManager.isKeyguardLocked`. If screen is off or locked, skips fetching/redrawing and returns cached `SnapshotStore` snapshot.
- Uses `refreshMutex.tryLock()` to avoid overlapping refreshes, requests GDH broadcast (`ACTION_REQUEST_DATA`), fetches `HealthDataRepository.fetchSnapshot(oldSnap)`, and only calls `WidgetUpdater.redraw()` if `fetchedAtMs`, latest glucose time, HR, or steps changed.

## 4. Real-Time Broadcast & Wrist-On Sync

### GlucoDataHandler / xDrip Receiver (`GdhBroadcastReceiver`)
- Listens to 8 actions (`de.michelinside.glucodatahandler.ACTION_GLUCOSE_DATA`, `GLUCOSE_DATA`, `GLUCODATA`, `GDH`, `ACTION_GLUCODATA_UPDATE`, `glucodata.Minute`, `com.eveningoutpost.dexdrip.BgEstimate`, `BG_READING`).
- Flattens nested `Bundle`s (`8s` async timeout), extracts sensor start time (`cgmSensorStartTimeMs`) & serial (`cgmSensorSerial`), live glucose (`20..600 mg/dL`, auto-converting `< 40f` mmol/L `* 18.016f`), timestamp (auto-converting sec `< 10B` to ms), and historical arrays/JSON.
- Persists to `GdhGlucoseDatabase` (1-min bucket) & `SnapshotStore` (48h cap), emits `GlucoseUpdateNotifier.notifyUpdate()`, enqueues to `HealthLogSyncManager` + triggers immediate worker, calls `GlucoseAlertManager.evaluateLatestReading()`, and redraws widgets.

### Wrist-On Auto-Sync Behavior
- **Watch (`SensorStreamService`)**: `evaluateOnWristState()` detects on-wrist transitions (`TYPE_LOW_LATENCY_OFFBODY_DETECT == 1f && hrStatus != -3`), immediately re-registers HR + Skin Temp trackers, enqueues packet, and flushes DataLayer (`isUrgentOverride = true`). Off-wrist requires `7_000ms` debounce before pausing trackers.
- **Phone (`AppPrefs.wristOnAutoSyncEnabled`)**: UI/Pref exists in Settings (`default = true`), along with `syncIntervalMinutes` (`15`), `abnormalHrAlertEnabled`, `hrHighThresholdBpm`, `hrLowThresholdBpm`, `dailyStreakReminderEnabled`, `quietHoursStartMinutes`, `quietHoursEndMinutes`. *Note*: in V1 these preference values are persisted in `AppPrefs` only; `RefreshWorker` uses fixed `15 min` and no HR/streak alert workers or quiet-hours checks are wired yet.

## 5. Alert & Reminder Triggers

### Glucose Alerts (`GlucoseAlertManager.kt`, `GlucoseAlertActionReceiver.kt`)
- **Stale guard**: ignores readings `> 10 min` old (`now - timestampMillis > 10 * 60_000L`) so Nightscout history never triggers alarms.
- **Urgent Low** (`CHANNEL_URGENT_LOW`, `NOTIF_ID_URGENT_LOW = 2001`, `IMPORTANCE_HIGH`, `setBypassDnd(true)`, `USAGE_ALARM` sound, vibration `[0,500,200,500,200,500]`):
  - Fires when `urgentLowAlertEnabled && mgdl <= urgentLowThresholdMgDl` (default `65`) and `now >= urgentLowSnoozedUntilMillis`.
  - Auto-snoozes for `alertSnoozeDurationMinutes` (`30m`) upon firing; `"Snooze (30m)"` action hits `GlucoseAlertActionReceiver`.
  - **Hysteresis reset**: clears snooze and cancels notification when `mgdl > urgentThreshold + 5`.
- **High Glucose** (`CHANNEL_HIGH`, `NOTIF_ID_HIGH = 2002`, `IMPORTANCE_HIGH`, `USAGE_NOTIFICATION` sound, vibration `[0,300,200,300]`):
  - Fires when `highAlertEnabled && mgdl >= highThresholdMgDl` (default `250`) and `now >= highSnoozedUntilMillis`.
  - Hysteresis reset & auto-cancel when `mgdl < highThreshold - 5`.

### Weigh-In Reminder (`WeightReminderWorker`, `WeightReminderNotifier`)
- Channel `"weight_reminder"`, ID `2003`. Deduplicated once per day via `weightReminderLastNotifiedDate == today.toString()`.
- Fires if Health Connect weight read succeeds and either no weight record exists or `daysSince >= thresholdDays` (`3d`) or `hoursSince >= thresholdDays * 24`. Skips silently if HC permission missing/unavailable.
