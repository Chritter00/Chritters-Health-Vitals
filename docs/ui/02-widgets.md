# 02 — Glance Home-Screen Widgets & Chart Bitmaps

## 1. Shared Widget Architecture (`widget/`)

- **All 4 widgets** use `SizeMode.Exact`, dark `Palette.BgOuter` (`#000000`) background, `cornerRadius(24.dp)`, and `clickable(actionStartActivity<MainActivity>())`.
- **`WidgetCommon.kt`**: `style(color, size, bold)`, `dpToPx(dp, density)`, `DashCard` (`Palette.Card`, `cornerRadius(18.dp)`, `padding(9.dp, 6.dp)`), `ReadingText`.
- **`WidgetReceivers.kt`**: `VitalsWidgetReceiver`, `CompactWidgetReceiver`, `TimeInRangeWidgetReceiver`, `GlucoseWidgetReceiver`. On `onEnabled()`, each schedules `RefreshScheduler.schedulePeriodic`, `MinuteRefreshScheduler.scheduleNext`, and starts `VitalsForegroundService` if enabled.
- **`RefreshActionCallback.kt`**:
  - `RefreshActionCallback`: runs `WidgetUpdater.refreshAll(context)` inside `withTimeout(8_000)`, falling back to `WidgetUpdater.redraw(context)` on error.
  - `SetTirTimeframeActionCallback`: updates `AppPrefs.tirTimeframeHours` + widget `PreferencesGlanceStateDefinition` (`TirTimeframePrefKey = intPreferencesKey("tir_timeframe_hours")`) and redraws `TimeInRangeGlanceWidget`.

## 2. Widget Specifications (`res/xml/*_widget_info.xml`)

### A. Vitals Overview (`VitalsGlanceWidget` / `vitals_widget_info.xml`)
- **Size**: `targetCellWidth="5"`, `targetCellHeight="3"`, `minWidth="300dp"`, `minHeight="180dp"`, `minResizeWidth="220dp"`, `minResizeHeight="140dp"`.
- **Layout**:
  - **Header**: `"Full Overview"` (`15.sp` Bold), `"Updated HH:mm"` / `"Tap to refresh"`, refresh icon (`16.dp`).
  - **Row 1 (`40%` height, `65..150dp`)**:
    - `GlucoseCard`: `"Blood Glucose"` + timestamp, readout (`24.sp`) + unit + trend arrow + `ZoneMeta` status pill, `ChartBitmapGenerator.glucoseLine(showAxis=false, dynamicYScale=true)`.
    - `HeartCard`: `"Heart rate"` + timestamp, `ChartBitmapGenerator.heartBars(slots=16)` with floating coral BPM pill (`#4D161C` bg, `#FF4D79` border), `"Range: min–max"`.
  - **Row 2 (flex middle, `>=65dp`)**:
    - `StepsCard`: `"Steps"` + `"X%"` + distance, `steps / goal`, `ChartBitmapGenerator.progressBar()`.
    - `SleepCard`: `"Sleep"` + `"start–end"`, `asleepMin`, `ChartBitmapGenerator.sleepBar()`, 2x2 dot grid (`Deep #7C4DFF`, `Light #4DA6FF`, `REM #00E5FF`, `Awake #FF4D79`).
  - **Row 3 (`25%` height, `42..58dp`)**: `BottomMetricsStrip` of 3 `MiniStatTile`s (`#1C1D22`, `cornerRadius(14.dp)`): `SpO2` (with avg), `Weight` (with relative date), `Avg HR`.

### B. Daily Snapshot (`CompactGlanceWidget` / `compact_widget_info.xml`)
- **Size**: `targetCellWidth="3"`, `targetCellHeight="2"`, `minWidth="180dp"`, `minHeight="110dp"`, `minResizeWidth="140dp"`, `minResizeHeight="110dp"`.
- **Responsive**: `isTall = size.height.value >= 160f` scales padding (`10.dp` vs `6.dp`), text (`12.5.sp` vs `11.5.sp`), and icons (`16.dp` vs `14.dp`).
- **Layout**: Header `"Daily Snapshot"` + refresh icon, then 6 `CompactRow` lines: `Blood Glucose`, `Heart Rate` (red pill badge `#EF4444`), `Steps` (with distance), `Sleep`, `SpO2 (Avg)`, `Weight`.

### C. Blood Glucose (`GlucoseGlanceWidget` / `glucose_widget_info.xml`)
- **Size**: `targetCellWidth="4"`, `targetCellHeight="2"`, `minWidth="250dp"`, `minHeight="110dp"`, `minResizeWidth="180dp"`, `minResizeHeight="110dp"`.
- **Layout**:
  - Header: `8.dp` sensor-age dot (`Format.cgmSensorAge`) + `"Blood Glucose"` + `"${sensorAgeInfo.fullStatusText} · $timeStr"` + refresh icon.
  - Hero Row: `30.sp` reading + unit + trend arrow + `ZoneMeta` pill (`6.dp` dot + label).
  - Graph: `ChartBitmapGenerator.glucoseLine(showAxis=true, dynamicYScale=false)`.
  - Tall footer (`h >= 160f`): 4-item zone legend (`ZoneRed`, `ZoneAmber`, `ZoneGreen`, `ZoneYellow`).

### D. Time in Range (`TimeInRangeGlanceWidget` / `time_in_range_widget_info.xml`)
- **Size**: `targetCellWidth="5"`, `targetCellHeight="3"`, `minWidth="280dp"`, `minHeight="180dp"`, `minResizeWidth="180dp"`, `minResizeHeight="110dp"`.
- **Data**: Reads live series directly from `GdhGlucoseDatabase.observeAll().first()` (fallback `SnapshotStore`) and precomputes `TirStats` for all 4 `AnalyticsWindow`s (`7d=168`, `14d=336`, `30d=720`, `90d=2160`).
- **Layout**:
  - Header: `"Time in Range"`, `"Target low–high unit (window)"`, `"${stats.inRangePct}%"` (`ZoneGreen`) `"In target"`, refresh icon.
  - 4 clickable timeframe chips (`7d`, `14d`, `30d`, `90d`) via `SetTirTimeframeActionCallback` (`Palette.Green` selected vs `PillUnselectedBg`).
  - `ChartBitmapGenerator.tirStackedBar()` (`14.dp` tall if `isTall`, else `9.dp`).
  - 5 `ZoneRow` breakdowns (`Very High`, `Elevated`, `In Range`, `Low Warning`, `Urgent Low`).
  - Bottom 3 `MiniTile`s (`#1E2025`, `cornerRadius(14.dp)`): `"Average"`, `"GMI (est. A1c)"`, `"Variability"`.

## 3. Bitmap Chart Engine (`ChartBitmapGenerator.kt`)

- Clamps all bitmaps to `MAX_W = 2400`, `MAX_H = 1200` (`ARGB_8888`).
- `glucoseLine(...)`: Catmull-Rom spline (`subdivisions = 6`), breaks lines on gaps `> 15 min`, draws target/warning shaded bands, dashed threshold reference lines, collision-avoiding Y ticks, X-axis time ticks, and glowing endpoint dot.
- `tirStackedBar(...)`: 5-segment horizontal pill (`#222226` track, `2f` gaps).
- `heartBars(...)`: `16` vertical min-max pill bars in `#EF4444` + latest BPM badge above latest slot.
- `sleepBar(...)` & `progressBar(...)`: rounded multi-segment / progress bars on `#2A2D35` track.
