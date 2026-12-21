# Health Vitals V2 Incremental Build Plan

Instructions for the V2 implementation agent: execute milestones **strictly in order**. Read only the listed docs for your current milestone before editing code, implement clean Hilt/KSP wiring, write unit tests where specified, and pass the build gate before starting the next milestone.

**Global Baseline Commands**
- Build check: `.\gradlew.bat :app:assembleDebug :chrittershealthvitals:assembleDebug`
- Unit test check: `.\gradlew.bat :app:testDebugUnitTest`

---

## Milestone 1: Core Setup, Unified DB Schema (V1 + V2), & Onboarding / Non-CGM & Sex-Aware Gate
- **Read First**:
  - `docs/00-index.md`, `docs/architecture/01-project-setup.md`, `docs/architecture/02-data-models-db.md`
  - `docs/v2-features/01-onboarding-and-modes.md`
  - Schema sections only of `docs/v2-features/02-food-and-scoring.md`, `03-meds-and-impacts.md`, `04-baselines-coaching.md`, `05-medical-records.md`, `07-cycle-tracking.md`
- **Deliverables**:
  - Scaffold `:app` with **KSP + Hilt** (`VitalsApp @HiltAndroidApp`, `MainActivity @AndroidEntryPoint`) while preserving `:chrittershealthvitals` Wear OS DataLayer package `com.chritter.healthvitals`.
  - Upgrade `AppRoomDatabase` (`gdh_glucose.db`) to `version = 6` with **non-destructive** `MIGRATION_5_6` adding all V2 tables (`user_mode_config` incl. `biological_sex` & `is_cycle_tracking_enabled`, `rolling_baselines` incl. `cycle_phase_segment`, `daily_coaching_briefs`, `food_entries`, `medications`, `med_schedules`, `med_dose_logs`, `med_impact_snapshots`, `medical_records`, `lab_biomarkers`, `cycle_logs`, `cycle_predictions`) and expose all DAOs via Hilt `@Provides`.
  - Implement `UserProfileRepository` (`user_profile_prefs` DataStore) + `UserModeRepository` (`AppPrefs` sync mirror) + `OnboardingScreen`/`OnboardingViewModel` (`AppScreen.ONBOARDING` Step 1 Biological Sex & conditional cycle setup fields).
  - Update `res/xml/file_paths.xml` (`food_photos/`, `medical_records/`, `exports/`, `cache/`).
- **Gate**: Fresh launch enters Onboarding; `FEMALE` defaults `isCycleTrackingEnabled = true` (opt-out works), `MALE` skips cycle fields (`false`), Non-CGM persists `isCgmEnabled = false`; `assembleDebug` + `MIGRATION_5_6` unit test pass.

## Milestone 2: Watch6 Classic, Health Connect, Nightscout & HealthLog Sync Engine
- **Read First**: `docs/architecture/03-health-sources.md`, `04-integrations.md`, `05-background-sync.md`, `docs/v2-features/01-onboarding-and-modes.md`, `07-cycle-tracking.md`
- **Deliverables**:
  - Port `StressMapper`, `HealthDataRepository`, `HealthConnectSource` (39 types + `NUTRITION`), `SamsungHealthSource` (EnergyScore), `SleepSessionResolver`, `WatchVitalsListenerService` + Wear `:chrittershealthvitals` (`SensorStreamService`, `WatchStressDatabase`).
  - Implement `CycleSyncManager` for conditional Health Connect read/write (`MenstruationPeriodRecord`, `MenstruationFlowRecord`, `OvulationTestRecord`, `BasalBodyTemperatureRecord`) gated by `isCycleTrackingEnabled`.
  - Port `NightscoutSyncManager`, `GdhBroadcastReceiver`, `GlucoseAlertManager` **with strict `isCgmEnabled` short-circuits**.
  - Port `HealthLogSyncOutbox`, `HealthLogApiService` (`health.chrittershomelab.xyz`), `HealthLogSyncManager`, `VitalsForegroundService`, `RefreshWorker`, `MinuteRefreshScheduler`.
- **Gate**: Mode-gating unit tests verify zero Nightscout calls / GDH writes when `!isCgmEnabled` and zero HC menstruation permission requests/syncs when `!isCycleTrackingEnabled`; full Wear + App build passes.

## Milestone 3: Core V1 UI Ported with Non-CGM & Cycle Mode Toggles
- **Read First**: `docs/ui/01-theme-components.md`, `03`..`08`, `docs/v2-features/01-onboarding-and-modes.md`, `07-cycle-tracking.md`
- **Deliverables**:
  - Port `Palette`, `VitalsIcons`, custom Canvas charts (`LiveStress24hChart`, `SkinTemp24hChart`, `VitalsChartGaps`), `EnergyScoreCard`, `DashboardScreen`, `SettingsScreen`, `PersonalProfileScreen` (incl. `BiologicalSex` selector), `AboutDeveloperScreen`.
  - Add conditional `CyclePhaseCard` + `CycleQuickLogSheet` on `VitalsScreen` (`05-screen-vitals.md`) and `SettingsSubRoute.CYCLE_TRACKING` (`08-settings-flows.md`), gated strictly by `isCycleTrackingEnabled` (with manual opt-in toggle in Settings).
  - Apply dynamic `DashboardTab` filtering (4 tabs when `!isCgmEnabled`), hide glucose `DashboardCardId`s & overview `MetricRow`, remove fake null-snapshot demo numbers, filter Settings + Settings search dynamically, and add Settings master `"CGM / Glucose Mode"` toggle.
- **Gate**: Unit tests (`HeartRateZoneCalculatorTest`, `SleepSessionAndScoreTest`, `VitalsChartGapAnchoringTest`) + UI state tests pass for CGM/Non-CGM and Cycle Enabled/Disabled states.

## Milestone 4: Rolling Baselines (Sex/Cycle-Aware) & Adaptive Gemma 3 1B Coaching
- **Read First**: `docs/v2-features/04-baselines-coaching.md`, `07-cycle-tracking.md`, `docs/architecture/04-integrations.md`, `docs/ui/07-screen-ai.md`
- **Deliverables**:
  - Port `LocalAiCoachManager` (MediaPipe CPU `maxTokens=1280`, `maxPromptTokens=750`) and `VitalsPromptBuilder` (removing dummy glucose defaults when `!isCgmEnabled`).
  - Implement `BaselineCalculator` (7d/30d/90d rolling mean/SD/Z-score with log-normal HRV + `0.4°F`/`3 bpm` floors, plus `FOLLICULAR` vs `LUTEAL` phase segmentation when `isCycleTrackingEnabled == true`), `CyclePhaseCalculator` (with Watch6 skin-temp biphasic correlation), `ReadinessScorer`, `BaselineComputeWorker`, and `AdaptiveCoachUseCase` (`<= 35`-token cycle phase slot when enabled, `0` tokens when disabled).
  - Wire Overview Readiness banner, `AI Insights` Adaptive Coach card, and `AppRoute.BASELINES_DETAIL`.
- **Gate**: Unit tests verify Z-score math, sample-day guards, luteal-phase baseline segmentation preventing false RHR/HRV/temp anomaly alerts, shift step scaling, prompt `<= 750` token budget, and CGM/cycle omission when disabled.

## Milestone 5: Food/Photo Logging & Dual-Mode Metabolic Scoring
- **Read First**: `docs/v2-features/02-food-and-scoring.md`, `07-cycle-tracking.md`, `docs/architecture/04-integrations.md`, `docs/ui/06-screen-activity.md`
- **Deliverables**:
  - Implement `FoodPhotoStorage` (`<= 1080px` JPEG under `filesDir/food_photos/`), `FoodLogRepository`, optional Gemma text macro parser, and HealthLog `NUTRITION` outbox enqueue.
  - Implement `MealScorer` (CGM postprandial glucose delta/iAUC vs Non-CGM HR/RMSSD/Stress autonomic load, walk-step filter, plus conditional mild luteal-phase insulin resistance insight when `isCycleTrackingEnabled == true`) and `MealScoringWorker` (`+130m`).
  - Build `FoodLogScreen`, `FoodDetailScreen`, `QuickLogMealSheet`, and `FoodLogViewModel`.
- **Gate**: Deterministic `MealScorer` unit tests pass for Steady/Moderate/Spike (CGM), Low/Mod/High Autonomic Load (Non-CGM), `INSUFFICIENT_DATA`, and conditional luteal insight gating.

## Milestone 6: Medication Tracker & Impact Correlation Engine
- **Read First**: `docs/v2-features/03-meds-and-impacts.md`, `docs/architecture/03-health-sources.md`
- **Deliverables**:
  - Implement `MedReminderWorker`, `MedAlertActionReceiver` (`med_reminders` channel, quiet hours respect, Snooze/Take/Skip), and 7d/30d adherence calculator.
  - Implement `MedImpactCalculator` (pre `[-60m,0]` vs post `[+onset,+window]` paired deltas, confounder overlap exclusion, `LOW/MODERATE/HIGH` confidence tiers) + inject `<= 45`-token med summary into `VitalsPromptBuilder`.
  - Build `MedsTrackerScreen`, `MedEditorScreen`, `MedImpactDetailScreen`, `MedsViewModel`.
- **Gate**: Unit tests verify confounder exclusion, minimum sample thresholds, CGM-disabled null glucose delta, and reminder action transitions.

## Milestone 7: Local Medical Records Vault & Opt-In AI Context
- **Read First**: `docs/v2-features/05-medical-records.md`, `docs/ui/07-screen-ai.md`
- **Deliverables**:
  - Implement `MedicalFileVault` (SAF copy to `filesDir/medical_records/`, `PdfRenderer` preview), canonical biomarker flag/trend engine (`BiomarkerTrendCalculator`), and strict local-only isolation (zero HealthLog outbox uploads).
  - Implement `MedicalContextFormatter` (`<= 60` tokens from `include_in_ai_context = 1` records) wired into `VitalsPromptBuilder`.
  - Build `MedicalRecordsVaultScreen`, `RecordDetailScreen`, `RecordEditorScreen`, `BiomarkerTrendScreen`.
- **Gate**: Unit tests verify `CRITICAL/LOW/HIGH/NORMAL` flags, trend delta calculation, opt-in gate, and token ceiling in `VitalsPromptBuilder`.

## Milestone 8: Glance Widget Overhaul & End-to-End Verification
- **Read First**: `docs/v2-features/06-widget-overhaul.md`, `docs/ui/02-widgets.md`, `docs/v2-features/01`..`04`, `07-cycle-tracking.md`
- **Deliverables**:
  - Implement `WidgetSnapshotRepository`, `BaselinesGlanceWidget`, `QuickActionsGlanceWidget` (`TakeNextMedActionCallback`), `CycleGlanceWidget` (disabled/hidden state when `!isCycleTrackingEnabled`), and upgrade `VitalsGlanceWidget`, `CompactGlanceWidget`, `GlucoseGlanceWidget`, `TimeInRangeGlanceWidget` for CGM vs Non-CGM rendering.
  - Wire `MainActivity` `EXTRA_QUICK_LOG_TYPE` (`"FOOD"|"MED"|"CYCLE"`) deep links and widget refresh hooks across `FoodLogDao`, `MedicationDao`, `CycleDao`, `BaselineComputeWorker`, and `UserModeRepository`.
- **Gate**: Full build (`:app:assembleDebug` + `:chrittershealthvitals:assembleDebug`), all unit tests pass (`:app:testDebugUnitTest`), widget state tests verify `CycleGlanceWidget` gating, and widget XML/receiver manifests verify cleanly.
