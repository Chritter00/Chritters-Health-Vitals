# 01 — Project Setup, Dependencies, Manifests & Wear OS DataLayer

## 1. Gradle Configuration & Versions

- **Gradle Wrapper**: `gradle-8.13-bin.zip` (`gradle/wrapper/gradle-wrapper.properties`)
- **JVM / Flags** (`gradle.properties`): `org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8`, `android.useAndroidX=true`, `kotlin.code.style=official`, `android.nonTransitiveRClass=true`.
- **Root `build.gradle.kts`**:
  - `com.android.application` `8.13.2`, `org.jetbrains.kotlin.android` `2.0.21`, `org.jetbrains.kotlin.plugin.compose` `2.0.21`, `org.jetbrains.kotlin.kapt` `2.0.21`.
- **`settings.gradle.kts`**: `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, `google()`, `mavenCentral()`, includes `:app` and `:chrittershealthvitals`.

### Mobile `:app` (`app/build.gradle.kts`)
- `namespace = "com.chritter.healthvitals"`, `applicationId = "com.chritter.healthvitals"`, `compileSdk = 36`, `minSdk = 29` (Samsung Health Data AAR requirement), `targetSdk = 35`, `versionCode = 1`, `versionName = "1.0"`, Java/Kotlin `17`, `compose = true`, `buildConfig = true`, `kotlin-parcelize`.
- **Dependencies**:
  - Networking: `retrofit2:retrofit:2.11.0`, `converter-gson:2.11.0`, `okhttp3:okhttp:4.12.0`, `logging-interceptor:4.12.0`
  - Room: `androidx.room:room-runtime:2.6.1`, `room-ktx:2.6.1`, `kapt("androidx.room:room-compiler:2.6.1")`
  - Samsung Health Data SDK: `files("libs/samsung-health-data-api-1.1.0.aar")` + transitive requirements `gson:2.10.1`, `kotlinx-coroutines-android:1.9.0`, `kotlinx-coroutines-play-services:1.9.0`
  - Health Connect & Storage: `androidx.health.connect:connect-client:1.1.0`, `androidx.datastore:datastore-preferences:1.1.1`
  - Background, Widgets & Wear: `androidx.work:work-runtime-ktx:2.10.0`, `androidx.glance:glance-appwidget:1.1.1`, `play-services-wearable:18.2.0`
  - On-Device AI: `com.google.mediapipe:tasks-genai:0.10.35`
  - UI & Lifecycle: `core-ktx:1.15.0`, `activity-compose:1.9.3`, `lifecycle-runtime-compose:2.8.7`, `lifecycle-viewmodel-compose:2.8.7`, `compose-bom:2024.12.01` (`ui`, `foundation`, `material3`, `material-icons-extended`), `testImplementation("junit:junit:4.13.2")`.

### Wear OS `:chrittershealthvitals` (`chrittershealthvitals/build.gradle.kts`)
- Same `applicationId = "com.chritter.healthvitals"` (required for DataLayer auto-pairing), `compileSdk = 36`, `minSdk = 30`, `targetSdk = 36`, `useLibrary("wear-sdk")`.
- **Dependencies**: `room:2.6.1` (`kapt`), `compose-bom:2024.09.00`, `activity-compose:1.13.0`, `core-splashscreen:1.2.0`, `wear.compose:compose-foundation:1.5.6`, `compose-material3:1.5.6`, `compose-ui-tooling:1.5.6`, `wear-tooling-preview:1.0.0`, `files("libs/samsung-health-sensor-api-1.4.1.aar")`, `play-services-wearable:18.0.0`, `work-runtime-ktx:2.9.1`.

## 2. V2 Migration Target: Hilt & KSP

V1 uses `kapt` (Room only) and manual thread-safe `getInstance(context)` singletons (`GdhGlucoseDatabase`, `WatchVitalsRepository`, `UserProfileRepository`, `NightscoutSyncManager`, `HealthLogSyncManager`, `LocalAiCoachManager`). For V2 clean rebuild:
1. Replace `org.jetbrains.kotlin.kapt` with **KSP** (`com.google.devtools.ksp` compatible with Kotlin `2.0.21`) for Room and Hilt compilers.
2. Add **Hilt** (`com.google.dagger.hilt.android`, `@HiltAndroidApp` on `VitalsApp`, `@AndroidEntryPoint` on `MainActivity` and services, `@HiltViewModel` on ViewModels, `@HiltWorker` via `androidx.hilt:hilt-work` + `Configuration.Provider`).
3. Provide Room DB, all DAOs, `AppPrefs`, `SnapshotStore`, `UserProfileRepository`, `HealthDataRepository`, `HealthLogApiService`, and `NightscoutClient` from Hilt `@Module @InstallIn(SingletonComponent::class)` bindings.
4. Keep `proguard-rules.pro`: `-keep class com.samsung.android.sdk.health.data.** { *; }`, `-keep class com.chritter.healthvitals.model.** { *; }`.

## 3. Permissions & Manifest Declarations

### Mobile (`app/src/main/AndroidManifest.xml`)
- **Network & System**: `INTERNET`, `SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_HEALTH`, `BODY_SENSORS`, `ACTIVITY_RECOGNITION`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`.
- **Health Connect Read Permissions** (39 record types + 2 meta): `READ_ACTIVE_CALORIES_BURNED`, `READ_BASAL_BODY_TEMPERATURE`, `READ_BASAL_METABOLIC_RATE`, `READ_BLOOD_GLUCOSE`, `READ_BLOOD_PRESSURE`, `READ_BODY_FAT`, `READ_BODY_TEMPERATURE`, `READ_BODY_WATER_MASS`, `READ_BONE_MASS`, `READ_CERVICAL_MUCUS`, `READ_DISTANCE`, `READ_ELEVATION_GAINED`, `READ_EXERCISE`, `READ_EXERCISE_ROUTE`, `READ_FLOORS_CLIMBED`, `READ_HEALTH_DATA_IN_BACKGROUND`, `READ_HEALTH_DATA_HISTORY`, `READ_HEART_RATE`, `READ_HEART_RATE_VARIABILITY`, `READ_HEIGHT`, `READ_HYDRATION`, `READ_INTERMENSTRUAL_BLEEDING`, `READ_LEAN_BODY_MASS`, `READ_MENSTRUATION`, `READ_MINDFULNESS`, `READ_NUTRITION`, `READ_OVULATION_TEST`, `READ_OXYGEN_SATURATION`, `READ_PLANNED_EXERCISE`, `READ_POWER`, `READ_RESPIRATORY_RATE`, `READ_RESTING_HEART_RATE`, `READ_SEXUAL_ACTIVITY`, `READ_SKIN_TEMPERATURE`, `READ_SLEEP`, `READ_SPEED`, `READ_STEPS`, `READ_TOTAL_CALORIES_BURNED`, `READ_VO2_MAX`, `READ_WEIGHT`, `READ_WHEELCHAIR_PUSHES`.
- **`<queries>`**: `com.google.android.apps.healthdata`, `com.sec.android.app.shealth`, `com.samsung.android.wear.shealth`.
- **`<application>`**: `allowBackup="false"`, `largeHeap="true"`, optional OpenCL `<uses-native-library>` (`libOpenCL.so`, `libOpenCL-car.so`, `libOpenCL-pixel.so`, `required="false"`).
- **Components**:
  - `MainActivity` (`LAUNCHER` + `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE`) & `ViewPermissionUsageActivity` `<activity-alias>` (`START_VIEW_PERMISSION_USAGE` + `HEALTH_PERMISSIONS`).
  - `VitalsForegroundService` (`foregroundServiceType="health"`, `exported="false"`).
  - `WatchVitalsListenerService` (`DATA_CHANGED` + `MESSAGE_RECEIVED`, `wear://*/vitals`, `exported="true"`).
  - Receivers: `MinuteRefreshReceiver` (`ACTION_MINUTE_REFRESH`), `GlucoseAlertActionReceiver`, `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`, `TIME_SET`, `TIMEZONE_CHANGED`), `GdhBroadcastReceiver` (8 GDH/xDrip actions), 4 Glance `AppWidgetProvider` receivers, and `FileProvider` (`${applicationId}.fileprovider`, `res/xml/file_paths.xml` exposing `exports/` and `cache/`).

### Wear OS (`chrittershealthvitals/src/main/AndroidManifest.xml`)
- **Permissions**: `BODY_SENSORS`, `ACTIVITY_RECOGNITION`, `com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA`, `android.permission.health.READ_HEART_RATE`, `android.permission.health.READ_SKIN_TEMPERATURE` (runtime gated on API 36+), `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_HEALTH`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`.
- **`<queries>`**: `com.samsung.android.service.health`, `com.samsung.android.service.health.tracking`.
- **Metadata / Features**: `<uses-feature android:name="android.hardware.type.watch" />`, `com.google.android.wearable` (`required="true"`), `wear-sdk` (`required="false"`), `com.google.android.wearable.standalone` = `true`.
- **Components**: `MainActivity`, `SensorStreamService` (`foregroundServiceType="health"`), `WearMessageListenerService` (`wear://*/measure_temp`), `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `QUICKBOOT_POWERON`).

## 4. Wear OS DataLayer Setup

- **Capability Handshake (`"active_ui"`)**:
  - Both mobile `MainActivity` (`onStart`/`onStop`) and Wear `MainActivity` (`onResume`/`onPause`) toggle `Wearable.getCapabilityClient(this).addLocalCapability("active_ui")` / `removeLocalCapability("active_ui")`.
  - Wear `SensorStreamService` subscribes to `CapabilityClient` (`FILTER_REACHABLE`) for `"active_ui"` to switch between `15_000L` ms urgent flushing (with `/vitals/live` messages) and `15 * 60 * 1000L` ms background batching.
- **Paths & Payloads**:
  - **`/vitals/state`** (`DataClient` `PutDataMapRequest`): carries latest fields (`bpm`, `isOnWrist`, `isCharging`, `lastSyncTimestamp`, `timestamp`, `hrvRmssdMs`, `stressLevel`, `isStressCalibrating`, `stressHistory`, `skinTempF`, `skinTempBaselineF`, `skinTempBaselineDeltaF`, `skinTempStatus`, `skinTempHistory`) plus `batchJson` (JSON array of buffered `VitalsPacket` objects). Calls `.setUrgent()` when `isForegroundUIActive`.
  - **`/vitals/live`** (`MessageClient`, only when `isForegroundUIActive`): single packet JSON object or `{"batch": [...]}` UTF-8 bytes sent to `connectedNodes`.
  - **`/measure_temp`** (`MessageClient` phone -> watch): sent by `WatchVitalsRepository.requestSkinTempMeasurement()` to all connected nodes; received by `WearMessageListenerService` to trigger a `45_000L` ms quick skin-temperature window.
