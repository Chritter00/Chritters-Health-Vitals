# 07 — AI Insights Screen (`AiInsightsScreen.kt`)

Rendered as `DashboardTab.AI_INSIGHTS` inside the `HorizontalPager` on `#000000` background (`padding(horizontal = 16.dp, vertical = 8.dp)`). Powered by `LocalAiCoachManager` (`Backend.CPU` MediaPipe `LlmInference`, 100% offline).

## 1. Container & Header (`SectionHeaderRow`)

- Outer container: `Surface` `#141414`, `20.dp` radius, `1.dp` `#262626` border, `16.dp` internal padding.
- **Header Row**:
  - Left: `"AI Health\nReport"` (`24.sp` Bold white, `28.sp` line height).
  - Right controls (`Column`, `Alignment.End`):
    - Model badge pill (`#231B29` bg, `#432D52` `1.dp` border): `"7-Day Analysis • $cleanModelName"` (`#D08CE0` `11.5.sp` Bold). `cleanModelName` formats filenames via `VitalsPromptBuilder.formatModelDisplayName` (default `"Gemma 3 1B"`).
    - Refresh pill button (`#242424` bg, `#363636` border, disabled during `Generating` / `LoadingModel`): `Icons.Default.Refresh` (`14.dp`) + `"Refresh"` / `"Refreshing..."`.
- **Subtitle Row**: `"LIVE DATA (updated ${HH:mm})"` when `Success.updatedAtMs > 0L`, else `"LIVE DATA"` (`12.sp` `TextTertiary`).

## 2. UI State Machine (`AiReportUiState`)

1. **`Idle`** -> `IdleCard`: `SparkleIcon` (`#AB47BC`, `36.dp`), `"Ready for On-Device Health Analysis"`, `"Generate AI Report"` purple pill button (`#AB47BC`) -> calls `aiManager.generateReport(displaySnapshot, watchVitalsState, energyScoreState)`.
2. **`MissingModel(searchedPaths)`** -> `MissingModelCard`:
   - `"No Offline AI Model Found"`, instructions to select a `.task`, `.litertlm`, or `.bin` Gemma model.
   - Displays each path from `LocalAiCoachManager.getSearchedDirectories()` (`filesDir/models`, `getExternalFilesDir("models")`, `filesDir`, `getExternalFilesDir(null)`).
   - Buttons: `"Re-scan Folders"` (`loadCachedReportIfAvailable()`) and `"Select .task Model"` (`ActivityResultContracts.OpenDocument` `arrayOf("*/*")` -> `importModelFromUri(uri)` -> auto-triggers `generateReport`).
3. **`LoadingModel(modelName)`** -> `GeneratingReportCard`: `#AB47BC` `CircularProgressIndicator`, `"AI is generating a report..."`, `"Analyzing your 7-day vitals locally on device"`.
4. **`Generating(partialText, modelName)`** -> Progressive Streaming:
   - Parses `state.partialText` on each 100ms update with `allowFallback = false`.
   - Shows `GeneratingReportCard` until `summary`, `doingWell`, or `needsImprovement` has content; then switches live to `ReportContent(report, telemetryBullets, isGenerating = true)` with an inline `14.dp` spinner next to `"Overall Summary"`.
5. **`Success(report, modelName, updatedAtMs)`** -> `ReportContent(..., isGenerating = false)`. Restored automatically from `AppPrefs` cache on launch.
6. **`Error(message, detailError)`** -> `ErrorCard` (`#291415` bg, `#5A2224` border): `"AI Generation Failed"`, `message`, optional `detailError`, `"Select Different .task Model"` (`OpenDocument`), and `"Try Again"` button.

## 3. Report Cards (`ReportContent`)

### Card 1: `OverallSummaryCard`
- Surface `#202020`, `16.dp` radius, `1.dp` `#2C2C32` border, `18.dp` padding.
- Title `"Overall Summary"` + AI narrative (`report.summary`, `#F2F2F2`, `14.5.sp`).
- `1.dp` `#2E2E2E` `HorizontalDivider`.
- Deterministic live telemetry bullets from `VitalsPromptBuilder.buildVitalsTelemetryBullets(...)` (`6.dp` vertical spacing, bold white label + `#B8BCC2` value):
  - `Energy Score`, `Blood Glucose` (emits `"No active CGM data available"` if empty), `Heart Rate`, `Stress & HRV`, `Skin Temp`, `Sleep`, `Activity & Body`.

### Card 2: `DoingWellCard`
- Surface `#202020`, `16.dp` radius, `1.dp` `#2C2C32` border, `4.dp` wide left `#34C759` accent bar (`IntrinsicSize.Min`).
- Title `"Doing Well"` + up to 3 `ReportItemRow` entries with green `CheckmarkCircleIcon` (`20.dp`), bold title, and `sanitizeItemDescription(subtitle)`.

### Card 3: `NeedsImprovementCard`
- Surface `#2B2112` with `#5C431C` border when `items.isNotEmpty()` (else `#202020` / `#2C2C32`), `4.dp` wide left `#E09F3E` accent bar.
- Title `"Needs Improvement"` + up to 3 `ReportItemRow` entries with amber `WarningTriangleIcon` (`20.dp`).
