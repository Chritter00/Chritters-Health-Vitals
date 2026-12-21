# Chritters Health Vitals — Architecture & V2 Rebuild Index

Comprehensive codebase audit and V2 rebuild specification for **Chritters Health Vitals** (`com.chritter.healthvitals`). Every formula, database column, threshold, and UI token in `architecture/` and `ui/` is extracted directly from V1 source.

## 1. Module & Package Structure

- **Root**: `settings.gradle.kts` includes `:app` (mobile phone + Glance widgets) and `:chrittershealthvitals` (Wear OS companion).
- **Mobile `:app`** (`minSdk 29`, `targetSdk 35`, `compileSdk 36`):
  - `com.chritter.healthvitals`: `VitalsApp`, `MainActivity`
  - `.ai`: `LocalAiCoachManager`, `VitalsPromptBuilder`
  - `.chart`: `ChartBitmapGenerator`, `VitalsChartGaps`
  - `.data`: `AppPrefs`, `SnapshotStore`, `GdhGlucoseDatabase` (`AppRoomDatabase`), `HealthDataRepository`, `HealthSource`, `HealthConnectSource`, `SamsungHealthSource`, `HealthConnectBaselineBackfillManager`, `SleepSessionResolver`, `WatchVitalsRepository`, `NightscoutClient`, `NightscoutSyncManager`, `HealthLogApiService` (`HealthLogClientFactory`), `HealthLogSyncManager`, `HealthLogSyncOutbox`, `UserProfile`, `UserProfileRepository`, `GlucoseUpdateNotifier`, `ErrorDescriber`
  - `.model`: `HealthModels`, `StressMapper`
  - `.service`: `VitalsForegroundService`, `WatchVitalsListenerService`, `GdhBroadcastReceiver`, `GlucoseAlertManager`, `GlucoseAlertActionReceiver`, `WeightReminderNotifier`
  - `.ui`: `Palette`, `VitalsIcons`, `DashboardScreen`, `DashboardViewModel`, `EnergyScoreCard`, `LiveStress24hChart`, `SkinTemp24hChart`, `AiInsightsScreen`, `SettingsScreen`, `SettingsViewModel`, `PersonalProfileScreen`, `PersonalProfileViewModel`, `AboutDeveloperScreen`, `VitalsViewModel`
  - `.util`: `Format`, `SystemReliabilityChecker`
  - `.widget`: `WidgetCommon`, `WidgetUpdater`, `WidgetReceivers`, `RefreshActionCallback`, `VitalsGlanceWidget`, `CompactGlanceWidget`, `GlucoseGlanceWidget`, `TimeInRangeGlanceWidget`
  - `.work`: `RefreshWorker`, `MinuteRefreshReceiver`, `MinuteRefreshScheduler`, `HealthLogSyncWorker`, `WeightReminderWorker`, `BootReceiver`
- **Wear OS `:chrittershealthvitals`** (`minSdk 30`, `targetSdk 36`, `compileSdk 36`):
  - `com.chritter.healthvitals.data`: `WatchStressDatabase` (`WatchAppRoomDatabase`)
  - `com.chritter.healthvitals.model`: `StressMapper`
  - `com.chritter.healthvitals.presentation`: `MainActivity` (`WearVitalsApp`), `WearIcons`, `theme/Theme`
  - `com.chritter.healthvitals.receiver`: `BootReceiver`
  - `com.chritter.healthvitals.service`: `SensorStreamService`, `WearMessageListenerService`, `ServiceWatchdogWorker`

## 2. Tech Stack Summary

| Layer | V1 Implementation | V2 Rebuild Target |
|---|---|---|
| Build / Compiler | Gradle 8.13, AGP 8.13.2, Kotlin 2.0.21, JVM 17 | Same + Hilt & KSP |
| DI / Codegen | Manual singletons + KAPT (Room) | Hilt DI + KSP |
| UI | Jetpack Compose (BOM `2024.12.01`), Material 3 | Same + Navigation / Modal sheets |
| Wear UI | Wear Compose Material 3 (`1.5.6`), SplashScreen | Same |
| Persistence | Room `2.6.1`, DataStore `1.1.1`, SharedPreferences | Room `v6+` (V1 + V2 tables) |
| Sensors / Health | Samsung Health Data `1.1.0`, Sensor `1.4.1`, Health Connect `1.1.0` | Same |
| Sync & Work | WorkManager `2.10.0`, AlarmManager, DataLayer `18.2.0` | Same + V2 scheduled jobs |
| Networking | Retrofit `2.11.0`, OkHttp `4.12.0`, `HttpURLConnection` (Nightscout) | Same |
| On-Device AI | MediaPipe GenAI `tasks-genai:0.10.35` (Gemma 3 1B `.task` CPU) | Same + Adaptive Coach |
| Widgets | Jetpack Glance `1.1.1` + Canvas Bitmap charts | Glance overhaul (CGM + Non-CGM) |

## 3. Master Documentation Map

### Architecture (V1 Audited)
- [01-project-setup.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/architecture/01-project-setup.md) — Gradle, dependencies, KAPT->KSP/Hilt plan, manifests, permissions, DataLayer
- [02-data-models-db.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/architecture/02-data-models-db.md) — Room entities, DAOs, migrations, DataStore, SharedPreferences, domain models
- [03-health-sources.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/architecture/03-health-sources.md) — Health Connect, Samsung Data/Sensor SDKs, Watch6 streaming, StressMapper, sleep & HR zones
- [04-integrations.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/architecture/04-integrations.md) — Nightscout backfill, HealthLog API sync, CSV/JSON export, Gemma 3 1B pipeline
- [05-background-sync.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/architecture/05-background-sync.md) — Foreground services, WorkManager, MinuteRefresh, GDH receiver, alerts & reminders

### UI Specifications (V1 Audited, Debug Menus Excluded)
- [01-theme-components.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/01-theme-components.md) — Palette, dynamic accents, shapes, `OneUICardPiece`, `VitalsIcons`, `Format`
- [02-widgets.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/02-widgets.md) — All 4 Glance widgets, XML metadata, `ChartBitmapGenerator`, refresh actions
- [03-screen-overview.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/03-screen-overview.md) — Navigation shell, bottom bar, Overview 10-row `LiveDataSection`, deep scroll
- [04-screen-glucose.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/04-screen-glucose.md) — Blood Glucose spline chart, scrub overlay, sensor badge, TIR & Glucose Insights
- [05-screen-vitals.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/05-screen-vitals.md) — Sleep & Recovery, Heart Rate ECG + zones, Live Stress & Skin Temp charts + Wear UI
- [06-screen-activity.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/06-screen-activity.md) — Steps + weekly ring tracker, 30d Weight Trend chart, Samsung Energy Score card
- [07-screen-ai.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/07-screen-ai.md) — `AiInsightsScreen`, state machine, model import/validation, report card rendering
- [08-settings-flows.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/ui/08-settings-flows.md) — Settings search, all sub-screens, dialogs, Personal Profile, About Developer

### V2 Feature Specs & Build Plan
- [01-onboarding-and-modes.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/01-onboarding-and-modes.md) — First-launch onboarding, biological sex, & global `isCgmEnabled` / cycle mode gating
- [02-food-and-scoring.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/02-food-and-scoring.md) — Food/photo logging, local storage, 2h postprandial CGM & Non-CGM meal scoring
- [03-meds-and-impacts.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/03-meds-and-impacts.md) — Medication/supplement schedule, dose logging, pre/post vital impact correlations
- [04-baselines-coaching.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/04-baselines-coaching.md) — Rolling 7d/30d/90d baselines (cycle-segmented) & adaptive Gemma 3 1B coaching
- [05-medical-records.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/05-medical-records.md) — Local lab vault, PDF/image attachments, biomarker trends, AI context toggle
- [06-widget-overhaul.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/06-widget-overhaul.md) — Dual-mode Glance widgets, baseline status, `CycleGlanceWidget`, one-tap Food/Meds quick-log
- [07-cycle-tracking.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/v2-features/07-cycle-tracking.md) — Conditional menstrual cycle logging, phase prediction, HC/skin-temp sync, & gating
- [v2-build-plan.md](file:///C:/Users/Christopher%20Odom/AndroidStudioProjects/HealthVitals/docs/prompts/v2-build-plan.md) — Incremental 8-milestone execution checklist for AI agents
