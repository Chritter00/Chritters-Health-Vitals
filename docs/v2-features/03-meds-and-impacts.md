# V2 Feature Spec: Medication Tracker & Impact Correlations

## 1. Purpose
Replaces V1's free-text `UserProfile.medicationsNotes` with structured medication/supplement schedules, dose adherence logging, quiet-hours-aware reminders, and a pre/post-dose **Impact Correlation Engine** measuring physiological effects on HR, HRV, Stress, Sleep, and Glucose.

---

## 2. Persistence Schema (`AppRoomDatabase` `version = 6`, `MIGRATION_5_6` in Milestone 1)

### Room Entities (`com.chritter.healthvitals.data.v2.meds`)
```kotlin
@Entity(tableName = "medications")
data class MedicationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "dosage_amount") val dosageAmount: Float,
    @ColumnInfo(name = "dosage_unit") val dosageUnit: String, // "mg" | "mcg" | "IU" | "mL" | "units" | "cap"
    @ColumnInfo(name = "category") val category: String, // "PRESCRIPTION" | "SUPPLEMENT" | "PRN"
    @ColumnInfo(name = "onset_min") val onsetMin: Int = 30,
    @ColumnInfo(name = "impact_window_min") val impactWindowMin: Int = 240,
    @ColumnInfo(name = "notes") val notes: String = "",
    @ColumnInfo(name = "is_active") val isActive: Boolean = true,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long
)

@Entity(
    tableName = "med_schedules",
    foreignKeys = [ForeignKey(entity = MedicationEntity::class, parentColumns = ["id"], childColumns = ["medication_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("medication_id")]
)
data class MedScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "medication_id") val medicationId: Long,
    @ColumnInfo(name = "minutes_of_day") val minutesOfDay: Int, // 0..1439
    @ColumnInfo(name = "days_of_week_mask") val daysOfWeekMask: Int = 0b1111111, // bit 0=Mon .. bit 6=Sun
    @ColumnInfo(name = "reminder_enabled") val reminderEnabled: Boolean = true,
    @ColumnInfo(name = "is_critical_ignore_quiet") val isCriticalIgnoreQuiet: Boolean = false
)

@Entity(
    tableName = "med_dose_logs",
    foreignKeys = [ForeignKey(entity = MedicationEntity::class, parentColumns = ["id"], childColumns = ["medication_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("medication_id"), Index("scheduled_at_ms"), Index("taken_at_ms")]
)
data class MedDoseLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "medication_id") val medicationId: Long,
    @ColumnInfo(name = "schedule_id") val scheduleId: Long? = null,
    @ColumnInfo(name = "scheduled_at_ms") val scheduledAtMs: Long? = null,
    @ColumnInfo(name = "taken_at_ms") val takenAtMs: Long? = null,
    @ColumnInfo(name = "status") val status: String, // "PENDING" | "TAKEN" | "SKIPPED" | "SNOOZED"
    @ColumnInfo(name = "snoozed_until_ms") val snoozedUntilMs: Long? = null,
    @ColumnInfo(name = "dose_multiplier") val doseMultiplier: Float = 1.0f,
    @ColumnInfo(name = "notes") val notes: String = ""
)

@Entity(
    tableName = "med_impact_snapshots",
    foreignKeys = [ForeignKey(entity = MedicationEntity::class, parentColumns = ["id"], childColumns = ["medication_id"], onDelete = ForeignKey.CASCADE)]
)
data class MedImpactSnapshotEntity(
    @PrimaryKey @ColumnInfo(name = "medication_id") val medicationId: Long,
    @ColumnInfo(name = "computed_at_ms") val computedAtMs: Long,
    @ColumnInfo(name = "paired_dose_count") val pairedDoseCount: Int,
    @ColumnInfo(name = "confounded_dose_count") val confoundedDoseCount: Int,
    @ColumnInfo(name = "confidence_tier") val confidenceTier: String, // "INSUFFICIENT" | "LOW" | "MODERATE" | "HIGH"
    @ColumnInfo(name = "hr_delta_bpm") val hrDeltaBpm: Float? = null,
    @ColumnInfo(name = "rmssd_delta_ms") val rmssdDeltaMs: Float? = null,
    @ColumnInfo(name = "stress_delta") val stressDelta: Float? = null,
    @ColumnInfo(name = "glucose_delta_mgdl") val glucoseDeltaMgdl: Float? = null,
    @ColumnInfo(name = "sleep_score_delta") val sleepScoreDelta: Float? = null,
    @ColumnInfo(name = "deep_rem_delta_min") val deepRemDeltaMin: Float? = null,
    @ColumnInfo(name = "summary_text") val summaryText: String
)
```

### Room DAO (`MedicationDao`)
- `observeActiveMedsWithSchedules(): Flow<List<MedWithSchedules>>`
- `observeDoseLogsForRange(startMs: Long, endMs: Long): Flow<List<MedDoseLogEntity>>`
- `observeImpactSnapshot(medId: Long): Flow<MedImpactSnapshotEntity?>`
- `getTakenDosesForMed(medId: Long, limit: Int = 30): List<MedDoseLogEntity>`
- `upsertMedication(...)`, `upsertSchedule(...)`, `logDose(...)`, `updateDoseStatus(...)`, `upsertImpactSnapshot(...)`

---

## 3. Reminder & Adherence Engine

### Notifications (`MedReminderWorker` & `MedAlertActionReceiver`)
- **Channel**: `med_reminders` (`NotificationManager.IMPORTANCE_HIGH`, created alongside V1 channels in `VitalsApp`).
- **Scheduling**: Daily `00:05` WorkManager job materializes `PENDING` rows in `med_dose_logs` for active schedules matching today's day-of-week bitmask and schedules `OneTimeWorkRequest` (or `AlarmManager.setExactAndAllowWhileIdle` if permitted) per reminder time.
- **Quiet Hours Rule**: Reads `AppPrefs.quietHoursStartMinutes` and `AppPrefs.quietHoursEndMinutes`. If reminder falls inside quiet hours and `isCriticalIgnoreQuiet == false`, post silent notification (`setSilent(true)`) without audible chime.
- **Action Buttons**:
  - `ACTION_MED_TAKEN`: updates `status = "TAKEN", taken_at_ms = now`, cancels notification, triggers `MedImpactWorker(medId)` delayed by `impactWindowMin + 5m`, and calls `WidgetUpdater.refreshAll(context)`.
  - `ACTION_MED_SNOOZE_15M`: updates `status = "SNOOZED", snoozed_until_ms = now + 15m`, re-enqueues reminder.
  - `ACTION_MED_SKIP`: updates `status = "SKIPPED"`.
- **Adherence Formula (7d / 30d)**: `taken / max(1, taken + skipped + overduePending) * 100`.

---

## 4. Impact Correlation Engine (`MedImpactCalculator`)

### Window Pairing & Confounder Guard
For each medication, inspect up to the latest `30` `TAKEN` logs where `now >= taken_at_ms + impact_window_min * 60_000L`:
1. **Confounder Check**: Check whether any *other* medication has a `TAKEN` log in `[t_dose - 120m, t_dose + 120m]`. Exclude confounded doses from the primary average (increment `confounded_dose_count`); expose an explicit `"Include Overlapping Doses"` toggle in UI detail view.
2. **Pre-Dose Baseline**: `[t_dose - 60 min, t_dose)`.
3. **Post-Dose Impact Window**: `[t_dose + onset_min, t_dose + impact_window_min]` (default `+30m..+240m`).

### Metric Deltas & Minimum Sample Guards
- **HR / RMSSD / Stress** (from `StressReadingDao`): Require `>= 3` readings in Pre AND `>= 6` in Post per dose. Compute `doseHrDelta = mean(post.hr) - mean(pre.hr)`, `doseRmssdDelta = median(post.rmssd) - median(pre.rmssd)`, `doseStressDelta = mean(post.stress) - mean(pre.stress)`.
- **Glucose** (from `GdhGlucoseDao`, **only when `AppPrefs.isCgmEnabled == true`**): Require `>= 2` Pre AND `>= 4` Post readings. Compute `doseGlucoseDelta = mean(post.mgdl) - mean(pre.mgdl)`. If `!isCgmEnabled`, store `glucoseDeltaMgdl = null`.
- **Sleep Impact**: If `t_dose` falls within `6 hours` prior to a resolved sleep session's `sleepStartMs`, compare that session's `sleepScore` and `(deepMin + remMin)` against the user's trailing 14-day mean on nights *without* that medication (`>= 3` dose nights & `>= 3` non-dose nights required).

### Aggregation & Confidence Tiers
- Average valid single-dose deltas across `n = paired_dose_count`:
  - `n == 0` -> `INSUFFICIENT`
  - `n in 1..2` -> `LOW`
  - `n in 3..6` -> `MODERATE`
  - `n >= 7` -> `HIGH`
- Generate `summary_text` deterministically (e.g., `"After 8 solo doses: HR -4.2 bpm, RMSSD +6.1 ms (High confidence)"`).
- Inject top 3 active meds + `MOD/HIGH` impact summaries (`<= 45` tokens) into `VitalsPromptBuilder` for Gemma coaching.

---

## 5. ViewModel State & UI Routes

```kotlin
data class MedsUiState(
    val todayItems: List<TodayDoseItem> = emptyList(),
    val activeMeds: List<MedWithSchedules> = emptyList(),
    val impactSnapshots: Map<Long, MedImpactSnapshotEntity> = emptyMap(),
    val adherence7dPct: Int = 100,
    val selectedMedId: Long? = null,
    val includeConfoundedInDetail: Boolean = false
)
```
- **Routes**:
  - `AppRoute.MEDS_TRACKER`: Today's scheduled checklist with one-tap `Take / Skip / Snooze`, PRN quick-log button, and 7d adherence pill.
  - `AppRoute.MED_EDITOR/{medId?}`: Name, dosage/unit, category, schedule times, days mask, `onsetMin`/`impactWindowMin`, critical quiet-hours override.
  - `AppRoute.MED_IMPACT/{medId}`: Pre/Post bar & delta cards, confidence badge, confounded toggle, and recent dose history.
  - Also accessible via Glance widget deep link `EXTRA_QUICK_LOG_TYPE = "MED"`.
