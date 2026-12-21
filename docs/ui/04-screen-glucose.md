# 04 — Glucose Screen (`DashboardTab.GLUCOSE`)

Rendered inside `LazyColumn(state = glucoseListState, padding(horizontal = 16.dp))` using segmented `OneUICardPiece` items so the large chart and analytics cards stay smooth to scroll.

## 1. Blood Glucose Card (`BloodGlucoseCardPiece`)

Split across `CardPiecePosition.TOP` (`blood_glucose_top`) and `CardPiecePosition.BOTTOM` (`blood_glucose_bottom`).

### Header & Hero Readout (`TOP`)
- **Header**: `GlucoseIcon` + `"Blood Glucose"` + `SensorAgePillBadge(Format.cgmSensorAge(prefs.cgmSensorStartTimeMs))` (green `<12d`, amber `12..13d`, red `>=14d`, `"Sensor Age active"` if unset).
- **Hero Row**:
  - Left: `32.sp` bold primary reading (`Format.glucoseValue(latest.mgdl, useImperial)`) + `14.sp` unit (`"mg/dL"` or `"mmol/L"`) + `20.sp` trend arrow (`GlucoseData.trendArrow()`: `↑↑`, `↗`, `→`, `↘`, `↓↓`).
  - Right: `ZoneMeta` status pill (`badgeBg` fill, `1.dp` `badgeBorder`, `7.dp` dot, `12.5.sp` bold label: `"Very high"`, `"Elevated"`, `"In Range"`, `"Low warning"`, `"Urgent low"`).
- **Timeframe Selector** (in-memory `inAppGlucoseTimeframeHours`, default `24`): 4 equal-width pill buttons (`3h`, `6h`, `12h`, `24h`). Selected uses `MaterialTheme.colorScheme.primary` / `onPrimary`; unselected uses `PillUnselectedBg` with `#3A3A40` border.

### Interactive Glucose Line Chart (`BOTTOM`, `220.dp` height)
- **Canvas (`GlucoseLineChartCanvas`)**:
  - Y-axis fixed floor `40f`, ceiling `max(prefs.graphMaxGlucose, 200f)` (configurable `250/300/350/400`).
  - Padding: `padLeft = 24f * density`, `padRight = 44f * density`, `padTop = 14f * density`, `padBottom = 26f * density`.
  - Background zone tints: target band `#2230D158`, elevated `#14FF9F0A`, low warning `#1AFFD60A`, urgent/very high `#26FF453A`/`#1AFF453A`.
  - Dashed horizontal threshold lines (`veryHigh`, `targetHigh`, `targetLow`, `urgentLow`) + 4 vertical time gridlines (`Color.White.copy(alpha = 0.08f)`).
  - Multi-zone Catmull-Rom spline (`subdivisions = 6`), breaks lines strictly on gaps `> 15 * 60_000L` (isolated single points draw `4.dp` dots), `3.2.dp` stroke, `alpha = 0.10f` area fill under segments.
  - Right-aligned Y threshold labels (`11.5.sp` bold) with vertical overlap collision avoidance (offsets or omits lower label when `< 0.8 * textHeight`).
  - Glowing endpoint marker (`10.dp` translucent halo, `5.5.dp` zone dot, `2.5.dp` white core).
  - X-axis ticks (5 evenly spaced points, `"h a"` if minute == 0 else `"h:mm a"`, hidden while scrubbing).
- **Touch Scrub Overlay**:
  - `pointerInput` `awaitEachGesture` tracks tap & horizontal drag along `plotW`, finding closest `GlucosePoint` in window.
  - Draws vertical white line (`1.5.dp`, `alpha = 0.85f`), white/zone highlighted dot (`6.dp`/`4.dp`), floating top badge (`#1E2025` fill, `zoneMeta.color` `1.dp` border, `Format.glucose(...)`), and bottom `h:mm a` timestamp.

## 2. Time in Range & Glucose Insights Card (`GlucoseAnalyticsCardPiece`)

Split across `TOP`, `MIDDLE`, and `BOTTOM` items using `tirTimeframeHours` (persisted via `AppPrefs.tirTimeframeHours`, normalized by `AnalyticsWindow`).

### Header & Stacked Bar (`TOP`)
- Target header: `"Target ${targetLow}–${targetHigh} $unitStr"` on left; `"${tirStats.inRangePct}%"` (`24.sp` bold `ZoneGreen`) + `"In target"` on right.
- Timeframe pills: `7d (168h)`, `14d (336h)`, `30d (720h)`, `90d (2160h)`.
- `12.dp` clipped pill stacked bar (`#222226` track, `2.dp` inter-segment gap) drawing `veryHighPct`, `highPct`, `inRangePct`, `lowPct`, `urgentLowPct`.

### Zone Breakdown Rows (`MIDDLE`)
5 `InAppZoneRow` items (`8.dp` colored dot, `13.sp` semibold label, `12.sp` range string, right-aligned `13.sp` bold `%`):
- `Very High` (`> veryHigh`), `Elevated` (`targetHigh–veryHigh`), `In Range` (`targetLow–targetHigh`), `Low Warning` (`urgentLow–targetLow`), `Urgent Low` (`< urgentLow`).

### 6-Tile Analytics Grid (`BOTTOM`)
Two rows of 3 equal-width `InAppMiniTile` cards (`#1E2025`, `12.dp` radius):
1. **Row 1**: `"Average"` (`unitStr`), `"GMI (est. A1c)"` (`3.31 + 0.02392 * avg`, `%`), `"Variability"` (`cvPct%` + status `"Stable"` `#30D158` if `cvPct <= 36%` else `"High"` `#FF9F0A`).
2. **Row 2**: `"Lowest"` (`unitStr`), `"Highest"` (`unitStr`), `"Std Dev"` (`unitStr`).
