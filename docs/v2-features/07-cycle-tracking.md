# V2 Feature Spec: Conditional Cycle Tracking

## 1. Purpose
Adds optional menstrual cycle logging, phase prediction, Health Connect read/write sync, Samsung Health skin temperature correlation, and cycle-aware vitals/coaching—strictly gated by `isCycleTrackingEnabled`.

---

## 2. Persistence Schema (`AppRoomDatabase` `version = 6`, `MIGRATION_5_6` in Milestone 1)

### Room Entities (`com.chritter.healthvitals.data.v2.cycle`)
```kotlin
@Entity(tableName = "cycle_logs", indices = [Index("start_date_ms"), Index("hc_record_id")])
data class CycleLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "start_date_ms") val startDateMs: Long,
    @ColumnInfo(name = "end_date_ms") val endDateMs: Long? = null,
    @ColumnInfo(name = "flow_intensity") val flowIntensity: String = "NONE", // "NONE"|"SPOTTING"|"LIGHT"|"MEDIUM"|"HEAVY"
    @ColumnInfo(name = "symptoms_json") val symptomsJson: String = "[]", // JSON list e.g. ["CRAMPS","FATIGUE"]
    @ColumnInfo(name = "basal_temp_f") val basalTempF: Float? = null,
    @ColumnInfo(name = "skin_temp_f") val skinTempF: Float? = null,
    @ColumnInfo(name = "ovulation_test") val ovulationTest: String? = null, // "NEGATIVE"|"POSITIVE"|"PEAK"
    @ColumnInfo(name = "ovulation_notes") val ovulationNotes: String = "",
    @ColumnInfo(name = "source") val source: String = "MANUAL", // "MANUAL" | "HEALTH_CONNECT"
    @ColumnInfo(name = "hc_record_id") val hcRecordId: String? = null,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long
)

@Entity(tableName = "cycle_predictions")
data class CyclePredictionEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "cycle_day") val cycleDay: Int,
    @ColumnInfo(name = "phase") val phase: String, // "MENSTRUAL"|"FOLLICULAR"|"OVULATION"|"LUTEAL"
    @ColumnInfo(name = "next_period_start_ms") val nextPeriodStartMs: Long,
    @ColumnInfo(name = "next_period_end_ms") val nextPeriodEndMs: Long,
    @ColumnInfo(name = "fertile_window_start_ms") val fertileWindowStartMs: Long,
    @ColumnInfo(name = "fertile_window_end_ms") val fertileWindowEndMs: Long,
    @ColumnInfo(name = "avg_cycle_length_days") val avgCycleLengthDays: Int = 28,
    @ColumnInfo(name = "avg_period_length_days") val avgPeriodLengthDays: Int = 5,
    @ColumnInfo(name = "confidence") val confidence: String = "ESTIMATED", // "ESTIMATED" | "CALIBRATED"
    @ColumnInfo(name = "computed_at_ms") val computedAtMs: Long
)
```

### Room DAO (`CycleDao`, Hilt `@Provides`)
- `observeLogsDesc(): Flow<List<CycleLogEntity>>`, `getLogsSince(cutoffMs: Long): List<CycleLogEntity>`
- `upsertLog(entity: CycleLogEntity): Long`, `deleteLogById(id: Long)`
- `observePrediction(): Flow<CyclePredictionEntity?>`, `upsertPrediction(entity: CyclePredictionEntity)`, `clearPrediction()`

### Phase Engine (`CyclePhaseCalculator`)
- Computes `cycleDay = daysBetween(latestPeriodStart, today) + 1`, `ovulationDay = avgCycleLengthDays - 14`.
- Phases: `MENSTRUAL` (`1..avgPeriodLengthDays`), `FOLLICULAR` (`periodEnd+1..ovulationDay-2`), `OVULATION` (`ovulationDay-1..ovulationDay+1`), `LUTEAL` (`ovulationDay+2..avgCycleLengthDays`).
- Shifts ovulation anchor when `ovulationTest in ["POSITIVE","PEAK"]` or sustained biphasic temp rise (`>= +0.4°F` for `>= 3d`) is detected (`confidence = "CALIBRATED"`).

---

## 3. Gating, Opt-In & Suppression Matrix

- **Storage**: Persist `biological_sex` (`"MALE" | "FEMALE" | "PREFER_NOT_TO_SAY"`) and `is_cycle_tracking_enabled` (`Boolean`) in `user_mode_config` (`AppRoomDatabase`), mirrored synchronously to `AppPrefs` (`vitals_prefs`) and `user_profile_prefs` DataStore (`UserProfileRepository`).
- **Defaults**: Selecting `FEMALE` defaults `isCycleTrackingEnabled = true` (explicit opt-out toggle in Onboarding & Settings). Selecting `MALE` or `PREFER_NOT_TO_SAY` defaults `isCycleTrackingEnabled = false` (manual opt-in available in Settings).
- **Strict Suppression When `isCycleTrackingEnabled == false`**:
  1. **UI & Widgets**: Hide `CyclePhaseCard` on `VitalsScreen` and quick-log sheet; `CycleGlanceWidget` displays disabled/hidden state without querying `cycle_logs`.
  2. **Permissions & Sync**: Exclude Health Connect menstruation/ovulation/BBT permissions from permission requests and `CycleSyncManager` / `HealthLogSyncManager` reads.
  3. **Baselines & AI**: Skip cycle-phase baseline segmentation (`04-baselines-coaching.md`), luteal meal scoring insights (`02-food-and-scoring.md`), and emit **0** cycle tokens in `VitalsPromptBuilder`.

---

## 4. Health Sources & Sensor Correlation

- **Health Connect Read/Write Permissions** (requested **only** when `isCycleTrackingEnabled == true`):
  - Read & Write: `MenstruationPeriodRecord`, `MenstruationFlowRecord`, `OvulationTestRecord`, `BasalBodyTemperatureRecord`.
  - Read (already declared in manifest): `CervicalMucusRecord`, `IntermenstrualBleedingRecord`.
- **`CycleSyncManager`**: Maps manual `cycle_logs` edits to Health Connect writes (`metadata.clientRecordId = "hv_cycle_$id"`) and imports external HC records deduplicated by `hc_record_id`.
- **Samsung Health Skin Temp Correlation**: Correlates Watch6 overnight skin temperature (`°F`, post-`skinTempBaselineRecalibratedAtMs`) across cycle days to confirm the `+0.4°F–0.8°F` luteal shift (`confidence = "CALIBRATED"`), discarding illness spikes (`>= +1.2°F` paired with `RHR z >= +1.5`).

---

## 5. Compose UI, Quick-Log Sheet & Glance Widget

- **`VitalsScreen` Cycle Phase Card (`CyclePhaseCard`, conditional)**:
  - Shown at top/dedicated slot on `DashboardTab.VITALS` only when `isCycleTrackingEnabled == true`.
  - Displays phase badge (`Menstrual` `#EF4444`, `Follicular` `#3B82F6`, `Ovulation` `#22C55E`, `Luteal` `#FCC01E`), `"Day X of Y"`, progress bar, `"Next period: MMM d–d"`, latest BBT/skin temp delta, and `"Log Cycle"` action.
- **Quick-Log Sheet (`CycleQuickLogSheet`)**:
  - Modal bottom sheet for period start/end date pickers, flow intensity chips (`Spotting | Light | Medium | Heavy`), symptom chips (`Cramps | Fatigue | Headache | Bloating | Mood`), optional BBT input, ovulation test status, and notes. Saving updates `CyclePhaseCalculator`, Health Connect, and `WidgetUpdater.refreshAll`.
- **Glance Widget (`CycleGlanceWidget` / `CycleGlanceWidgetReceiver`)**:
  - Compact 2x2 / 4x1 tile showing cycle day, phase badge, and next-period countdown; renders `"Cycle Tracking Off — Tap for Settings"` disabled/hidden state if `isCycleTrackingEnabled == false`.
- **ViewModel (`CycleViewModel`)**: Exposes `CycleUiState(isCycleTrackingEnabled, biologicalSex, prediction, recentLogs, avgCycleLengthDays, avgPeriodLengthDays, isQuickLogOpen)`.
