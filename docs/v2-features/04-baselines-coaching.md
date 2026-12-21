# V2 Feature Spec: Rolling Baselines & Adaptive Gemma Coaching

## 1. Purpose
Computes rolling `7d`, `30d`, and `90d` personal baselines for key vitals, detects statistically meaningful personal deviations, scales daily targets dynamically from recovery + shift state, and feeds compact signals into Gemma 3 1B within its strict `750`-token prompt ceiling.

---

## 2. Persistence Schema (`AppRoomDatabase` `version = 6`, `MIGRATION_5_6` in Milestone 1)

### Room Entities (`com.chritter.healthvitals.data.v2.baselines`)
```kotlin
@Entity(
    tableName = "rolling_baselines",
    indices = [Index(value = ["date_key", "metric_key", "window_days", "cycle_phase_segment"], unique = true)]
)
data class RollingBaselineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "date_key") val dateKey: String, // "YYYY-MM-DD"
    @ColumnInfo(name = "metric_key") val metricKey: String, // "RHR"|"HRV_LN_RMSSD"|"HRV_RMSSD_MS"|"SKIN_TEMP_F"|"SLEEP_MIN"|"SLEEP_SCORE"|"STEPS"|"GLUCOSE_TIR"
    @ColumnInfo(name = "window_days") val windowDays: Int, // 7 | 30 | 90
    @ColumnInfo(name = "cycle_phase_segment") val cyclePhaseSegment: String = "ALL", // "ALL" | "FOLLICULAR" | "LUTEAL"
    @ColumnInfo(name = "today_value") val todayValue: Float?,
    @ColumnInfo(name = "mean_value") val meanValue: Float,
    @ColumnInfo(name = "std_dev") val stdDev: Float,
    @ColumnInfo(name = "sample_days") val sampleDays: Int,
    @ColumnInfo(name = "z_score") val zScore: Float?,
    @ColumnInfo(name = "status_flag") val statusFlag: String, // "NORMAL"|"ELEVATED"|"SUPPRESSED"|"INSUFFICIENT"
    @ColumnInfo(name = "computed_at_ms") val computedAtMs: Long
)

@Entity(tableName = "daily_coaching_briefs")
data class DailyCoachingBriefEntity(
    @PrimaryKey @ColumnInfo(name = "date_key") val dateKey: String,
    @ColumnInfo(name = "readiness_score") val readinessScore: Int, // 0..100
    @ColumnInfo(name = "readiness_tier") val readinessTier: String, // "OPTIMAL"|"GOOD"|"FAIR"|"LOW"
    @ColumnInfo(name = "scaled_step_target") val scaledStepTarget: Int,
    @ColumnInfo(name = "scaled_sleep_target_min") val scaledSleepTargetMin: Int,
    @ColumnInfo(name = "shift_mode_label") val shiftModeLabel: String, // "ON_SHIFT"|"POST_SHIFT"|"OFF_DAY"
    @ColumnInfo(name = "triggers_json") val triggersJson: String,
    @ColumnInfo(name = "ai_headline") val aiHeadline: String,
    @ColumnInfo(name = "ai_guidance") val aiGuidance: String,
    @ColumnInfo(name = "focus_actions_json") val focusActionsJson: String,
    @ColumnInfo(name = "model_filename") val modelFilename: String?,
    @ColumnInfo(name = "generated_at_ms") val generatedAtMs: Long
)
```

### Room DAOs
- `BaselineDao`: `observeBaselinesForDate(dateKey: String, phaseSegment: String = "ALL"): Flow<List<RollingBaselineEntity>>`, `observeMetricHistory(metricKey: String, windowDays: Int, phaseSegment: String = "ALL", limit: Int): Flow<List<RollingBaselineEntity>>`, `upsertAll(items: List<RollingBaselineEntity>)`.
- `CoachingDao`: `observeBrief(dateKey: String): Flow<DailyCoachingBriefEntity?>`, `getLatestBrief(): DailyCoachingBriefEntity?`, `upsert(brief: DailyCoachingBriefEntity)`.

---

## 3. Rolling Baseline Formulas & Deviation Thresholds

### Daily Metric Extraction (`BaselineCalculator`)
Computed over trailing `7`, `30`, and `90` calendar days ending on `dateKey`:
1. **`RHR`**: Health Connect `RestingHeartRateRecord` daily bpm; fallback 25th percentile of Watch6 `stress_readings.hr` during `SleepSessionResolver` window.
2. **`HRV_RMSSD_MS` & `HRV_LN_RMSSD`**: Median of overnight/quiet `stress_readings.rmssd` (clamped `[5f, 250f]`); Z-scores MUST run on `ln(rmssd_ms)` because RMSSD is right-skewed.
3. **`SKIN_TEMP_F`**: Mean overnight `stress_readings.skin_temp_c * 9f / 5f + 32f`, using only readings after `AppPrefs.skinTempBaselineRecalibratedAtMs`.
4. **`SLEEP_MIN` & `SLEEP_SCORE`**: Daily resolved duration and composite score from `SleepSessionResolver`.
5. **`STEPS`**: Daily total from `HealthDataRepository`.
6. **`GLUCOSE_TIR`**: Computed **only when `AppPrefs.isCgmEnabled == true`** (`% in [glucoseLow, glucoseHigh]`). Omitted in Non-CGM mode.

### Minimum Sample Guards, Floors & Z-Scores
- Active window thresholds: `7d >= 4` days, `30d >= 10` days, `90d >= 21` days. Primary baseline = `30d` (fallback `7d` during initial 10 days; `90d` shown as seasonal anchor). If below minimum, `status_flag = "INSUFFICIENT"`.
- Noise floor `sigma = max(sampleStdDev, floor)` avoids false alerts on tight baselines:
  - Floors: `RHR = 3.0 bpm`, `HRV_LN_RMSSD = 0.12`, `SKIN_TEMP_F = 0.4 °F`, `SLEEP_MIN = 30.0 min`, `STEPS = 1200f`.
- `zScore = ((todayValue - mean30d) / sigma).coerceIn(-4f, 4f)`.
- **Anomaly Flag Rules**:
  - `RHR`: `zScore >= +1.5f` -> `"ELEVATED"`
  - `HRV_LN_RMSSD`: `zScore <= -1.5f` -> `"SUPPRESSED"`
  - `SKIN_TEMP_F`: `(todayValue - mean30d) >= +0.8f || zScore >= +1.8f` -> `"ELEVATED"`
  - `SLEEP_MIN`: `todayValue < 0.85f * AppPrefs.sleepTargetMinutes` -> `"SUPPRESSED"`

### Cycle-Phase Segmentation (`isCycleTrackingEnabled == true`)
- When `AppPrefs.isCycleTrackingEnabled == true` and an active `CyclePredictionEntity` exists (`07-cycle-tracking.md`), `BaselineCalculator` segments `30d`/`90d` historical days for `RHR`, `HRV_LN_RMSSD`, `HRV_RMSSD_MS`, and `SKIN_TEMP_F` into `FOLLICULAR` (`MENSTRUAL`/`FOLLICULAR` days) vs. `LUTEAL` (`OVULATION`/`LUTEAL` days).
- Today's Z-score and anomaly flags evaluate against the matching phase segment (`min >= 4` phase-matched days; falls back to `cycle_phase_segment = "ALL"` during initial cycles) so expected luteal shifts (`+1–4 bpm` RHR, lower HRV, `+0.4–0.8°F` skin temp) do not trigger false anomaly alerts or Readiness penalties.
- When `isCycleTrackingEnabled == false`, only `cycle_phase_segment = "ALL"` rows are computed.

---

## 4. Readiness-Scaled Targets & Adaptive Gemma 3 1B Coaching

### Deterministic Readiness & Target Scaling (`ReadinessScorer`)
Always computed locally in Kotlin before calling Gemma:
1. Base score = `EnergyScore` (`0..100`), or Watch6 HRV+Sleep fallback (`50 + clamp((hrvZ * 15) + ((sleepMin / targetMin - 1) * 30), -40, +40)`).
2. Penalties: `-8` (`RHR ELEVATED`), `-10` (`HRV_LN_RMSSD SUPPRESSED`), `-10` (`SKIN_TEMP_F ELEVATED`), `-8` (`SLEEP_MIN SUPPRESSED`), `-5` per active 24h flag (`nicotineUsed24h`, `cannabisUsed24h`, `alcoholUsed24h`). Clamp `0..100`.
3. **Target Multipliers** applied to `AppPrefs.stepGoal` and `AppPrefs.sleepTargetMinutes`:
   - `80..100` (`"OPTIMAL"`): `steps = round(stepGoal * 1.10f)`, `sleepAdd = 0 min`
   - `65..79` (`"GOOD"`): `steps = stepGoal`, `sleepAdd = 0 min`
   - `45..64` (`"FAIR"`): `steps = round(stepGoal * 0.85f)`, `sleepAdd = +30 min`
   - `0..44` (`"LOW"`): `steps = round(stepGoal * 0.65f)`, `sleepAdd = +45 min`
4. **Shift-Work Override**: Using `UserProfile.isUserOnShift(nowMs)` and `workDays`: if currently on shift OR `sleepMin < 360` after a workday, cap `stepMultiplier <= 0.80f` and enforce `+45 min` sleep recovery buffer (`shift_mode_label = "ON_SHIFT" | "POST_SHIFT" | "OFF_DAY"`).

### Adaptive Gemma 3 1B Engine (`AdaptiveCoachUseCase`)
- Scheduled at `05:30` daily via `BaselineComputeWorker` and manually refreshable in `AI Insights`.
- **Prompt Budget Discipline**: Honors `LocalAiCoachManager` CPU limits (`Backend.CPU`, `maxTokens = 1280`, `maxPromptTokens = 750`, raw context capped at `2000` chars). `VitalsPromptBuilder` constructs a dense `~250`-token telemetry packet containing:
  - Readiness score/tier, scaled step/sleep target, shift status, 24h substance flags.
  - Only `!= NORMAL` baseline Z-scores (e.g., `RHR +5.2bpm z=+1.7`, `HRV -16% z=-1.6`).
  - Trailing 24h meal score avg (`FoodLogDao`), med adherence/effects (`MedicationDao`), and optional flagged labs (`<= 60` tokens).
  - **Cycle Phase Slot (`<= 35` tokens, `isCycleTrackingEnabled == true` only)**: Appends a compact summary (e.g., `"Cycle: Luteal D21/28 (+0.5°F expected temp shift; next period ~7d)."`) within the `<= 750`-token ceiling; emits **0** cycle tokens when `isCycleTrackingEnabled == false`.
  - **Mode Gate**: Zero CGM/glucose lines injected when `!AppPrefs.isCgmEnabled`.
- **Output & Fallback**: Requests 3 short structured sections (`HEADLINE`, `GUIDANCE`, `ACTIONS`) parsed deterministically into `DailyCoachingBriefEntity`. If no Gemma `.task`/`.litertlm` model is loaded or `GenAiException` occurs, populate deterministic template copy from `ReadinessScorer` triggers so UI never fails blank.

---

## 5. ViewModel State & UI Routes

```kotlin
data class BaselinesCoachingUiState(
    val selectedWindowDays: Int = 30, // 7 | 30 | 90
    val baselines: List<RollingBaselineEntity> = emptyList(),
    val flaggedCount: Int = 0,
    val todayBrief: DailyCoachingBriefEntity? = null,
    val isRefreshingCoach: Boolean = false
)
```
- **Routes**:
  - `Overview` top banner: Readiness gauge + scaled step/sleep target pill + warning badge when any metric `!= NORMAL`.
  - `DashboardTab.AI_INSIGHTS`: Adaptive Daily Coach card (`aiHeadline`, `aiGuidance`, shift badge, `focusActions`) paired with V1 `ParsedAiReport` section.
  - `AppRoute.BASELINES_DETAIL`: Interactive `7d / 30d / 90d` segmented pill + metric cards showing `today vs mean ± SD` and Z-score status pills.
