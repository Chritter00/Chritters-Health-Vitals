# V2 Feature Spec: Glance Widget Overhaul

## 1. Purpose
Upgrades V1's fixed CGM-centric Jetpack Glance widgets (`GlanceAppWidget` + `GlanceAppWidgetReceiver`) to support both CGM and Non-CGM modes seamlessly, surface rolling 30d baseline status, and provide one-tap Meal & Medication quick-logging directly from the home screen.

---

## 2. Widget Inventory & Mode Behavior

| Widget Class & Receiver | Grid Size | `isCgmEnabled == true` | `isCgmEnabled == false` |
|---|---|---|---|
| `VitalsGlanceWidget` / `VitalsGlanceWidgetReceiver` | 5x3 (Resizable) | Top slot: live `mg/dL` + spline bitmap + TIR; bottom vitals + `+ Meal` / `+ Med` bar | Top slot: Readiness score + 30d Baselines (`RHR`, `HRV`, `Temp`, `Sleep`) + HRV sparkline; `+ Meal` / `+ Med` bar |
| `CompactGlanceWidget` / `CompactGlanceWidgetReceiver` | 3x2 | Row 1 `Glucose` + `HR`, `Steps`, `Sleep`, `Meds x/y` + `+ Meal` / `+ Med` pills | Row 1 `Readiness / RHR` + `HRV`, `Steps`, `Sleep`, `Meds x/y` + `+ Meal` / `+ Med` pills |
| `BaselinesGlanceWidget` / `BaselinesGlanceWidgetReceiver` *(New)* | 4x2 | 4-tile 30d deviation grid (`RHR`, `HRV`, `Temp`, `Sleep`) | Identical 4-tile 30d deviation grid (`RHR`, `HRV`, `Temp`, `Sleep`) |
| `QuickActionsGlanceWidget` / `QuickActionsGlanceWidgetReceiver` *(New)* | 4x1 | Large `+ Log Meal` button + one-tap `Take Next Med` button | Identical large `+ Log Meal` button + one-tap `Take Next Med` button |
| `GlucoseGlanceWidget` & `TimeInRangeGlanceWidget` | 4x2 / 3x2 | Unchanged live CGM spline and TIR/GMI stacked bars | Renders muted dark tile: `"CGM Mode Disabled — Tap for Settings"` |
| `CycleGlanceWidget` / `CycleGlanceWidgetReceiver` *(New)* | 2x2 / 4x1 | **Gate (`isCycleTrackingEnabled == true`)**: Cycle day (`"Day X/Y"`), phase pill (`Menstrual`/`Follicular`/`Ovulation`/`Luteal`), next-period countdown, tap -> `CycleQuickLogSheet` | **Gate (`isCycleTrackingEnabled == false`)**: Renders disabled/hidden muted tile `"Cycle Tracking Off — Tap for Settings"` with zero `cycle_logs` queries |

---

## 3. Shared Widget Snapshot & Bitmap Cache

### Fast Non-Blocking Data Contract (`WidgetSnapshotRepository`)
Because Glance `provideGlance()` runs in an `AppWidgetProvider` window budget, all Room/DataStore queries are consolidated into a lightweight synchronous-friendly JSON snapshot + `AppPrefs`:
```kotlin
data class WidgetSummaryState(
    val isCgmEnabled: Boolean,
    val updatedAtMs: Long,
    val glucoseMgdl: Int?,
    val glucoseTrendArrow: String?,
    val tirPercent: Int?,
    val gmiPercent: Float?,
    val readinessScore: Int?,
    val readinessTier: String?,
    val heartRateBpm: Int?,
    val stepsToday: Int,
    val scaledStepTarget: Int,
    val sleepMinutes: Int?,
    val spo2Percent: Int?,
    val lastMealScore: Int?,
    val lastMealTitle: String?,
    val medsTakenToday: Int,
    val medsDueToday: Int,
    val nextDueMedId: Long?,
    val nextDueMedLabel: String?, // e.g. "Magnesium 400mg · 21:00"
    val rhrStatus: String, // "NORMAL" | "ELEVATED" + delta string
    val hrvStatus: String, // "NORMAL" | "SUPPRESSED" + delta string
    val tempStatus: String,
    val sleepStatus: String,
    val isCycleTrackingEnabled: Boolean = false,
    val cycleDay: Int? = null,
    val cyclePhase: String? = null,
    val daysUntilNextPeriod: Int? = null
)
```
- **Pre-rendered Bitmaps** (`WidgetBitmapStore` inside `filesDir/widget_charts/`):
  - `cgm_24h.png`: rendered by `ChartBitmapGenerator` only when `isCgmEnabled == true`.
  - `hrv_24h.png` & `stress_24h.png`: rendered for Non-CGM `VitalsGlanceWidget` top visual slot and refreshed in `WidgetUpdater`.

### Refresh Triggers
`WidgetUpdater.refreshAll(context)` MUST be invoked on:
- `RefreshWorker`, `MinuteRefreshReceiver` (throttled `>= 60s`), `WatchVitalsRepository` sync, `NightscoutSyncManager` (CGM mode).
- V2 hooks: `UserModeRepository.setCgmEnabled()`, `UserModeRepository.setCycleTrackingEnabled()`, `BaselineComputeWorker` completion, `FoodLogDao` insert/score update, `MedicationDao` dose logged/taken, and `CycleDao` log/prediction update.

---

## 4. Interactive Actions & Deep Links

### 1. One-Tap Medication Completion (`TakeNextMedActionCallback : ActionCallback`)
- Reads `nextDueMedId` (and optional `doseLogId`) from `ActionParameters`.
- Inside `onAction(context, glanceId, parameters)`:
  - Updates `med_dose_logs` row to `status = "TAKEN", taken_at_ms = System.currentTimeMillis()`.
  - Cancels any matching notification on channel `med_reminders`.
  - Enqueues `MedImpactWorker(medId)` (`+impactWindowMin + 5m`) and refreshes all Glance widgets (`WidgetUpdater.refreshAll(context)`) so the launcher immediately decrements `medsDueToday` or advances to the next med.
  - Fallback if `nextDueMedId == null`: launches `MainActivity` with `EXTRA_QUICK_LOG_TYPE = "MED"`.

### 2. Quick-Log Meal & Deep-Link Contract
- `+ Log Meal` uses `actionStartActivity<MainActivity>` with `Intent` extras:
  - `MainActivity.EXTRA_QUICK_LOG_TYPE = "FOOD"` -> opens `AppScreen.MAIN` directly into `QuickLogMealSheet` (Photo / Text capture ready in 1 tap).
  - `MainActivity.EXTRA_QUICK_LOG_TYPE = "MED"` -> opens `AppRoute.MEDS_TRACKER`.
  - `MainActivity.EXTRA_QUICK_LOG_TYPE = "CYCLE"` -> opens `CycleQuickLogSheet` when `isCycleTrackingEnabled == true`, or routes to `SettingsSubRoute.CYCLE_TRACKING` when `false`.
  - `MainActivity.EXTRA_TARGET_ROUTE = "BASELINES"` / `"SETTINGS"` -> routes cleanly after verifying `onboardingCompleted == true`.

### 3. Visual Tokens (`WidgetPalette`)
- Reuse dark theme: surface `#141416`, border `#1F1F24`, inner pill `#1E2025`, primary `#FFFFFF`, secondary `#8E8E93`, plus semantic accents `Glucose=#22C55E`, `EnergyScore=#FCC01E`, `HeartRate=#EF4444`, `StepsGreen=#52D11D`, `Sleep=#3B82F6`. Enforce `>= 48.dp` minimum tap target height on `QuickActionsGlanceWidget` buttons.

---

## 5. Manifest & `appwidget-provider` Checklist
- Declare `BaselinesGlanceWidgetReceiver`, `QuickActionsGlanceWidgetReceiver`, and `CycleGlanceWidgetReceiver` in `AndroidManifest.xml` under `android.appwidget.action.APPWIDGET_UPDATE` with `res/xml/baselines_widget_info.xml` (`minWidth=250dp, minHeight=110dp`), `res/xml/quick_actions_widget_info.xml` (`minWidth=250dp, minHeight=40dp`), and `res/xml/cycle_widget_info.xml` (`minWidth=110dp, minHeight=110dp`).
- Ensure `updatePeriodMillis="1800000"` (`30 min`) on widget XML infos as fallback alongside `WidgetUpdater` push updates.
