# V2 Feature Spec: Onboarding & Non-CGM Mode Gate

## 1. Purpose
Introduces a first-launch 4-step onboarding flow (`mode & biological sex`, `age/conditions`, `shift schedule`, `substance baseline`) and global `isCgmEnabled` + `isCycleTrackingEnabled` toggles so users run Health Vitals cleanly without unwanted glucose charts, Nightscout calls, or cycle tracking UI.

---

## 2. Persistence Schema (`AppRoomDatabase` Migration `5 -> 6`)

### Room Entity (`com.chritter.healthvitals.data.v2.mode`)
```kotlin
@Entity(tableName = "user_mode_config")
data class UserModeConfigEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "is_cgm_enabled") val isCgmEnabled: Boolean,
    @ColumnInfo(name = "cgm_source_mode") val cgmSourceMode: String, // "GDH_AND_NIGHTSCOUT" | "NIGHTSCOUT_ONLY" | "GDH_ONLY" | "NONE"
    @ColumnInfo(name = "biological_sex") val biologicalSex: String = "PREFER_NOT_TO_SAY", // "MALE" | "FEMALE" | "PREFER_NOT_TO_SAY"
    @ColumnInfo(name = "is_cycle_tracking_enabled") val isCycleTrackingEnabled: Boolean = false,
    @ColumnInfo(name = "avg_cycle_length_days") val avgCycleLengthDays: Int = 28,
    @ColumnInfo(name = "avg_period_length_days") val avgPeriodLengthDays: Int = 5,
    @ColumnInfo(name = "onboarding_completed") val onboardingCompleted: Boolean,
    @ColumnInfo(name = "onboarding_version") val onboardingVersion: Int = 2,
    @ColumnInfo(name = "completed_at_ms") val completedAtMs: Long? = null,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long
)
```

### Room DAO
```kotlin
@Dao
interface UserModeConfigDao {
    @Query("SELECT * FROM user_mode_config WHERE id = 1")
    fun observeConfig(): Flow<UserModeConfigEntity?>

    @Query("SELECT * FROM user_mode_config WHERE id = 1")
    suspend fun getConfig(): UserModeConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserModeConfigEntity)

    @Query("""
        UPDATE user_mode_config
        SET is_cgm_enabled = :enabled, cgm_source_mode = :sourceMode, updated_at_ms = :nowMs
        WHERE id = 1
    """)
    suspend fun updateCgmMode(enabled: Boolean, sourceMode: String, nowMs: Long)

    @Query("""
        UPDATE user_mode_config
        SET biological_sex = :sex, is_cycle_tracking_enabled = :cycleEnabled,
            avg_cycle_length_days = :avgCycleDays, avg_period_length_days = :avgPeriodDays, updated_at_ms = :nowMs
        WHERE id = 1
    """)
    suspend fun updateCycleConfig(sex: String, cycleEnabled: Boolean, avgCycleDays: Int, avgPeriodDays: Int, nowMs: Long)
}
```

### Migration & `AppPrefs` / DataStore Mirror
- **`MIGRATION_5_6`**: Creates `user_mode_config` and inserts row `id = 1` (`biological_sex = 'PREFER_NOT_TO_SAY'`, `is_cycle_tracking_enabled = 0`, `avg_cycle_length_days = 28`, `avg_period_length_days = 5`). Existing V1 installs upgrading (detected if `gdh_glucose` has rows or `vitals_prefs.nightscout_url` is non-blank) seed `onboarding_completed = 1, is_cgm_enabled = 1`; fresh installs seed `onboarding_completed = 0, is_cgm_enabled = 0, cgm_source_mode = "NONE"`.
- **Sync Mirrors**: `UserModeRepository` mirrors `is_cgm_enabled`, `onboarding_completed`, `biological_sex`, and `is_cycle_tracking_enabled` into `AppPrefs` (`vitals_prefs`) for synchronous non-suspend reads (`GdhBroadcastReceiver`, `WidgetUpdater`, `GlanceAppWidget`, `VitalsPromptBuilder`) and syncs `biological_sex` to `user_profile_prefs` DataStore (`UserProfileRepository`).

---

## 3. Onboarding Flow (`AppScreen.ONBOARDING`)

### Navigation Gate
- Extend `enum class AppScreen { ONBOARDING, MAIN, SETTINGS }`.
- `MainActivity` observes `UserModeRepository.configFlow`: if `onboardingCompleted == false`, render `OnboardingScreen`; otherwise render `MAIN`.

### 4-Step Wizard (`enum class OnboardingStep { MODE_SELECT, PROFILE_CONDITIONS, SHIFT_SUBSTANCE, PERMISSIONS_SETUP }`)
1. **Step 1 — Profile & Mode (`MODE_SELECT`)**:
   - **Tracking Mode**:
     - Card A (`"General Vitals & Coaching"`): Sets `isCgmEnabled = false`, `cgmSourceMode = "NONE"`. Highlights Watch6 HR/HRV/Stress, Sleep, Baselines, Meals, Meds, Labs.
     - Card B (`"CGM & Metabolic Tracking"`): Sets `isCgmEnabled = true`, `cgmSourceMode = "GDH_AND_NIGHTSCOUT"`. Enables Glucose tab, TIR/GMI, GDH/Nightscout, Urgent/High alerts.
   - **Biological Sex (`Male` | `Female` | `Prefer not to say`)**:
     - Selecting **`Female`** (`FEMALE`) sets `isCycleTrackingEnabled = true` by default and conditionally reveals optional cycle setup fields inside the wizard: **Last Period Start Date** (optional date picker), **Average Cycle Length** (default `28` days), **Average Period Length** (default `5` days), plus an explicit toggle to skip/disable cycle tracking.
     - Selecting **`Male`** (`MALE`) or **`Prefer not to say`** (`PREFER_NOT_TO_SAY`) keeps `isCycleTrackingEnabled = false` and skips all cycle setup fields completely (manual opt-in remains available in Settings).
2. **Step 2 — Demographics & Medical Conditions**:
   - Birth date selector writing `UserProfile.birthDateMs` (`user_profile_prefs` DataStore).
   - Condition chips: `Type 1 Diabetes`, `Type 2 Diabetes`, `Prediabetes`, `Hypertension`, `Sleep Apnea`, `Thyroid`, `Asthma`, `Dyslipidemia`, `Anxiety` + `customConditions` free text.
   - Heuristic suggestion banner (non-blocking): selecting T1D/T2D offers a one-tap chip to enable `isCgmEnabled = true`.
3. **Step 3 — Work Schedule & Substance Baseline**:
   - `workDays: Set<Int>` (`java.time.DayOfWeek` ISO values `1..7`), `shiftStartMinutes` (`0..1439`), `shiftEndMinutes` (`0..1439`).
   - Baseline `SubstanceFrequency` selectors + 24h recent flags (`nicotineUsed24h`, `cannabisUsed24h`, `alcoholUsed24h`) persisted via `UserProfileRepository.updateProfile(...)`.
4. **Step 4 — Permissions & Integrations**:
   - Request Health Connect permissions (`HealthConnectSource`, requesting menstruation/ovulation/BBT read/write **only** when `isCycleTrackingEnabled == true`), `POST_NOTIFICATIONS`, and Samsung Health connection check.
   - **Conditional block** (`isCgmEnabled == true` only): Optional Nightscout URL + API Token fields and GDH broadcast setup link.
   - Finishing calls `UserModeRepository.completeOnboarding(...)` (seeding initial `cycle_logs` / `cycle_predictions` if `isCycleTrackingEnabled && lastPeriodStartMs != null`), triggers initial sync, and opens `AppScreen.MAIN`.

---

## 4. Global Non-CGM Mode (`isCgmEnabled == false`) Behavior Matrix

| Subsystem | V1 Behavior | V2 Behavior When `isCgmEnabled == false` |
|---|---|---|
| `DashboardTab` | 5 tabs (`Overview`, `Glucose`, `Vitals`, `Activity`, `AI Insights`) | 4 tabs (`DashboardTab.GLUCOSE` excluded from `visibleTabs`); pager index clamped safely |
| `DashboardCardId` | Includes `BLOOD_GLUCOSE`, `GLUCOSE_ANALYTICS` | Both IDs filtered out; Overview `LiveDataSection` omits the Blood Glucose `MetricRow` |
| Null Snapshot Placeholders | Shows `"-- mg/dL"`, `"84 / 100"`, `"85 bpm"`, `"6h 30m"`, etc. | Remove ALL hardcoded demo literals; display `"--"` when metric absent |
| `GdhBroadcastReceiver` | Always persists `GdhGlucoseEntity` | Early-return immediately when `!appPrefs.isCgmEnabled` |
| `NightscoutSyncManager` / `RefreshWorker` | Queries `/api/v1/entries.json` if configured | Skip Nightscout HTTP requests completely when `!isCgmEnabled` |
| `GlucoseAlertManager` | Evaluates thresholds and posts notifications | Suppress evaluation and cancel active urgent-low / high notifications |
| `VitalsPromptBuilder` | Defaults missing glucose to `108 mg/dL`, `95% TIR`, `6.1 GMI` in telemetry object | Omit `hasGlucose` completely; emit zero Blood Glucose / TIR / GMI tokens into Gemma's `750`-token prompt |
| `SettingsScreen` & Search | Shows Target Range, Glucose Alerts, Nightscout, Glucose chart timelines | Hide glucose-only sections and filter them from Settings search; expose master `"CGM / Glucose Mode"` switch |
| Glance Widgets | Shows glucose spline & TIR/GMI widgets | `VitalsOverview` & `DailySnapshot` show Baselines/Readiness (`06-widget-overhaul.md`); Glucose widgets show disabled state |
| Cycle Tracking (`!isCycleTrackingEnabled`) | N/A in V1 | Hides `CyclePhaseCard`, disables `CycleGlanceWidget`, omits HC menstruation permissions, skips cycle baseline/meal/AI prompt context (`07-cycle-tracking.md`) |

---

## 5. ViewModel Contract & UI Routes

### State & Actions (`com.chritter.healthvitals.ui.v2.onboarding`)
```kotlin
data class OnboardingUiState(
    val currentStep: OnboardingStep = OnboardingStep.MODE_SELECT,
    val isCgmEnabled: Boolean = false,
    val cgmSourceMode: String = "NONE",
    val biologicalSex: BiologicalSex? = null, // MALE | FEMALE | PREFER_NOT_TO_SAY
    val isCycleTrackingEnabled: Boolean = false,
    val lastPeriodStartMs: Long? = null,
    val avgCycleLengthDays: Int = 28,
    val avgPeriodLengthDays: Int = 5,
    val birthDateMs: Long? = null,
    val medicalConditions: Set<String> = emptySet(),
    val customConditions: String = "",
    val workDays: Set<Int> = setOf(1, 2, 3, 4, 5),
    val shiftStartMinutes: Int = 540,
    val shiftEndMinutes: Int = 1020,
    val nicotineFreq: SubstanceFrequency = SubstanceFrequency.NONE,
    val cannabisFreq: SubstanceFrequency = SubstanceFrequency.NONE,
    val alcoholFreq: SubstanceFrequency = SubstanceFrequency.NONE,
    val nightscoutUrl: String = "",
    val nightscoutToken: String = "",
    val healthConnectGranted: Boolean = false,
    val isSaving: Boolean = false
)
```
- **Intents**: `selectMode(isCgmEnabled)`, `selectBiologicalSex(sex)` (auto-defaults `isCycleTrackingEnabled = (sex == BiologicalSex.FEMALE)`), `setCycleTrackingEnabled(enabled)`, `updateCycleSetup(lastPeriodStartMs, avgCycleDays, avgPeriodDays)`, `updateDemographics(...)`, `updateShiftAndSubstance(...)`, `setNightscout(url, token)`, `nextStep()`, `previousStep()`, `completeOnboarding()`.
- **Settings Switch**: `SettingsViewModel` exposes `isCgmEnabled`, `biologicalSex`, and `isCycleTrackingEnabled` `StateFlow`s via `UserModeRepository`, calling `WidgetUpdater.refreshAll(context)` and `SettingsUpdateNotifier.notifySettingsChanged()`.

### UI Styling Rules
- Reuse `Palette.BgOuter` (`#000000`), `Palette.Card` (`#141416`), `Palette.CardBorder` (`#1F1F24`), and `Palette.Glucose` (`#22C55E`) / `Palette.EnergyScore` (`#FCC01E`) accents from `01-theme-components.md`.
