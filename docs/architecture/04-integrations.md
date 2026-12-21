# 04 — External Integrations, Exports & On-Device Gemma 3 1B

## 1. Nightscout CGM Backfill (`NightscoutClient.kt`, `NightscoutSyncManager.kt`)

- **URL Normalization (`cleanNightscoutUrl`)**: trims whitespace/slashes and strips trailing `/api/v1/entries.json`, `/api/v1/entries`, or `/api/v1`. Requires `http://` or `https://`.
- **Authentication**: sends `token` URL query parameter AND `api-secret` header (`SHA-1` hex of token unless already 40-char hex).
- **Endpoint**: `GET $cleanUrl/api/v1/entries.json?count=$count&find[date][$gte]=$startEpochMs&find[date][$lte]=$endEpochMs` (`connectTimeout = 15s`, `readTimeout = 20s`, `User-Agent: HealthVitals-Android/1.0`). Parses `sgv` or `mbg` (`20..600 mg/dL`) and `date` / `mills` / `time`, normalizing timestamp to 1-min buckets (`rawTimeMs - (rawTimeMs % 60_000L)`, `isGdh = false`).
- **Sync Strategy (`NightscoutSyncManager`)**:
  - `checkAndAutoSync()` (runs on `MainActivity.onCreate` and `SettingsViewModel.triggerSyncNow()`): skips if URL blank; triggers full 90d backfill if `gdh_glucose.db` is empty, or incremental sync if latest reading is `> 15 min` old (`GAP_THRESHOLD_MS`).
  - Full import (`syncHistory(true)`): walks backwards `90 days` in `14-day` chunks (`CHUNK_MAX_COUNT = 25_000`), inserting with `OnConflictStrategy.IGNORE` so live GDH points are never overwritten.
  - Incremental (`syncHistory(false)`): queries from `latestMs - 5 min` (clamped `>= now - 90d`).
  - On non-empty fetch: saves `lastNightscoutSyncMs`, updates `SnapshotStore`, calls `GlucoseUpdateNotifier.notifyUpdate()`, `WidgetUpdater.redraw()`, and enqueues fetched points into HealthLog outbox.

## 2. HealthLog REST API Sync (`HealthLogApiService.kt`, `HealthLogSyncManager.kt`)

- **Target Server**: user-configured via `AppPrefs.healthLogBaseUrl` (e.g. `https://health.chrittershomelab.xyz`) and Bearer token (`healthLogApiToken`). `HealthLogClientFactory` uses an OkHttp `dynamicInterceptor` to rewrite scheme/host/port dynamically (`15s` connect, `20s` read/write, `HttpLoggingInterceptor.Level.BODY`).
- **Endpoints (`HealthLogApiService`)**:
  - `POST api/measurements/batch` (`HealthLogBatchRequest(entries: List<HealthLogBatchEntryDto>)`)
  - `POST api/measurements` (single entry fallback + `testConnection()` probe with `{}`)
- **DTO (`HealthLogBatchEntryDto`)**: `type`, `value`, `startDate`, `endDate`, `measuredAt`, `unit`, `hkIdentifier`, `clientEntryId`, `externalId`, `uuid` (last 3 share deterministic ID).
- **Sources Enqueued (`syncPendingOutbox(chunkSize = 250)`)**:
  1. GDH / Nightscout glucose (`BLOOD_GLUCOSE`, `mg/dL`, `HKQuantityTypeIdentifierBloodGlucose`)
  2. Snapshot metrics (`HEART_RATE`, `STEPS`, `SLEEP`, `SPO2`, `WEIGHT`, `CALORIES`)
  3. All 30+ Health Connect record types via `HealthConnectSource.fetchAllReadEntities` (incremental since `lastHcFetchTimeMs - 5m`, clamped `>= now - 24h`, initial `2h`)
  4. Samsung Health SDK (`HEART_RATE`, `SLEEP`, `SPO2`, `WEIGHT`, past `24h`)
  5. Watch Room `stress_readings` (`HEART_RATE_VARIABILITY` ms, `STRESS_SCORE` score, `HEART_RATE` bpm) & `WatchVitalsRepository` (`SKIN_TEMPERATURE` degC, `liveHr`).
  - **Explicitly excluded**: `ENERGY_SCORE`, `STRESS_Z_SCORE`, `DEVICE_CHARGING`, `DEVICE_OFF_WRIST` are blocked by `isValidHealthLogMetricType` and purged before sync to avoid server Zod schema errors.
- **Sync Execution & Error Handling**:
  - Guarded by `syncMutex`. Processes `250` pending rows per loop with `1500ms` inter-batch delay.
  - `2xx` or `409 Conflict` -> `markSynced` (`409` treated as idempotent success).
  - `404` / `400` / `422` on batch -> falls back to individual `POST api/measurements` calls per entry; parses server `issues` / `errors` Zod paths for audit logs.
  - `429 Rate Limited` -> reads `Retry-After` header (default `60_000ms`), returns `HealthLogSyncResult.RateLimited`, schedules one-time WorkManager retry.
  - `401` / `403` -> `FatalError`. `5xx` / network error -> `TransientError` (`Result.retry()` in worker).
  - Prunes `SYNCED` rows older than `30 days`.

## 3. CSV / JSON Export (`SettingsScreen.kt` & `file_paths.xml`)

- **V1 Implemented Behavior**: `SettingsScreen` "Export & Diagnostics" dialog (`doExport("csv" | "json")`) creates directory `ctx.getExternalFilesDir(null)/exports` and writes `vitals_export_<yyyyMMdd_HHmmss>.<csv|json>` containing a 3-line summary header: `"HealthVitals Export ($format)\nExported: ${Date()}\nFormat Version: 1.0\n"`.
- **`FileProvider` Pre-configured**: `AndroidManifest.xml` registers `${applicationId}.fileprovider` with `res/xml/file_paths.xml` (`<external-files-path name="exports" path="exports/" />`, `<cache-path name="cache" path="." />`). *Note for V2*: full Room/Snapshot CSV & JSON serialization and `Intent.ACTION_SEND` via `FileProvider.getUriForFile` are not yet wired in V1.

## 4. On-Device Gemma 3 1B Pipeline (`LocalAiCoachManager.kt`, `VitalsPromptBuilder.kt`)

- **Model Discovery (`findModelFile`)**: searches `filesDir/models`, `getExternalFilesDir("models")`, `filesDir`, `getExternalFilesDir(null)` for `.task`, `.bin`, or `.litertlm` files (`>= 1_000_000` bytes).
  - Validates header: rejects HTML/JSON error pages and compressed ZIP files (`ZipEntry.STORED` required for `.task`); auto-purges corrupted internal copies.
  - `importModelFromUri(uri)` clears external FUSE copies and streams via `ContentResolver` into `filesDir/models/`, saving `prefs.aiModelFilename`.
- **MediaPipe Inference (`buildLlmInferenceOptions`)**: `LlmInference.Backend.CPU`, `maxTokens = 1280`, `maxTopK = 20`. Retries once after `resetLlmInference()` if session fails; detects `llm_litert_opencl_executor` / compressed ZIP errors.
- **Prompt Assembly & Token Safeguard (`VitalsPromptBuilder`)**:
  - `buildUserProfileContext`: injects Age, Medical Conditions + Other Conditions + Medications/Notes, Work Schedule + `"Currently On Shift"` / `"Off Work"` status, and Nicotine/Cannabis/Alcohol frequency + 24h usage.
  - `buildVitalsContext`: extracts 7 channels (Energy Score, Blood Glucose, Heart Rate, Stress & HRV, Skin Temp, Sleep, Activity & Body). *Note*: when `hasGlucose == false`, `extractTelemetryData` fills placeholder numbers internally, while `buildVitalsContext` checks `if (vitals.hasGlucose)` and emits `"Blood Glucose: No active CGM data available"`.
  - **Safeguard**: `maxPromptTokens = 750` (estimated at `ceil(length / 3.5)`). Compacts verbose parentheticals first, then hard-truncates telemetry context so prompt + response never exceeds `maxTokens` (also caps raw context at `2000` chars).
- **Streaming & Output Parsing (`parseAiReport`)**:
  - Streams partial chunks every `100ms` into `AiReportUiState.Generating(partialText, modelName)`.
  - Parses `SUMMARY:`, `DOING_WELL:`, `NEEDS_IMPROVEMENT:` (case-insensitive variants), unescapes `\n`/backslashes, strips outer parens and raw telemetry echoes, deduplicates sentences, and falls back to `buildPersonalizedFallbackReport` if final generation output lacks sections (`allowFallback = false` during streaming).
  - Caches `summary`, `doingWell`, `needsImprovement`, `modelName`, and `updatedAtMs` in `AppPrefs`.
