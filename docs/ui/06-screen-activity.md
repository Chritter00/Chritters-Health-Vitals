# 06 — Activity Screen (`DashboardTab.ACTIVITY`)

Rendered in `LazyColumn(state = activityListState, padding(horizontal = 16.dp))` with 3 cards separated by `cardSpacing` (`14.dp` standard, `8.dp` compact).

## 1. Activity & Movement Card (`ActivityMovementCard`)

- **Header**: `StepsIcon` (`Palette.Steps` `#52D11D`) + `"Steps"` + badge `"🔥 ${streakDays}-Day Streak"` on `Palette.StepsBadgeBg` (`0x2652D11D`).
- **Hero Progress Row**:
  - Left: `"Steps Today"` (`12.sp` `TextSecondary`), `"${Format.int(steps)} / ${Format.int(goal)}"` (`26.sp` bold `#52D11D`; `goal = stepGoal.coerceAtLeast(1000)`).
  - Right: `"$distStr (${(progress * 100).toInt()}%)"` (fallback distance `"0.0 mi"`).
- **Progress Bar**: `8.dp` rounded pill (`Palette.Track` `#3A3A3C` background, `Palette.Steps` `#52D11D` fill).
- **7-Day Step Goal Tracker**:
  - Subheader `"This Week's Step Goal Tracker"` (`11.5.sp` SemiBold).
  - 7 equal-weight columns (`M T W T F S S`) each with a `28.dp` `Canvas` progress ring (`2.5.dp` `#3A3A40` track, `PillUnselectedBg` inner fill or solid `Palette.Steps` when `metGoal`, `-90°` clockwise `#52D11D` partial arc when `!metGoal`, centered black `"✓"` when `metGoal`) and `10.sp` day label below.
- **Footer**: `"Active Burn: ${activeKcal} kcal"` and `"Total Burn: ${totalKcal} kcal"` (`"--"` if missing).

## 2. Weight Trend Card (`WeightTrendCard`)

- **Header**: `WeightIcon` (`Palette.Weight` `#7C4DFF`) + `"Weight"` + badge on `Palette.AmberBadgeBg` (`0x267C4DFF`):
  - `"● No Data"` (`weightData == null`), `"● 30d Active"` (`delta30dLbs() == null`), or `"● +/-X.X lbs (30d)"` (`Palette.Amber`).
- **Hero Row**: `"Current Weight"` in `Format.weight(displayKg, useImperial)` (`28.sp` bold `Palette.Amber`, fallback `"--"`).
- **30-Day Trend Chart** (`140.dp` height, `Palette.PillUnselectedBg` `#1D1D21`, `12.dp` radius):
  - Empty state: `"No weight readings in the last 30 days"`.
  - Canvas (`padLeft = 12.dp`, `padRight = 48.dp`, `padTop = 22.dp`, `padBottom = 24.dp`):
    - 3 horizontal dashed gridlines (`Color.White.copy(alpha = 0.15f)`) at High, Midpoint, Low.
    - Right-aligned Y labels (`maxVal`, `midVal`, `minVal`, `%.1f`, `10.sp`).
    - Bottom X labels (`"MMM d"` start/mid, `"Today"` if latest reading is today else `"MMM d"`).
    - `2.dp` `Palette.Amber` polyline, intermediate dots (`3.dp` Amber + `1.5.dp` white core), highlighted endpoint (`5.dp` white + `3.5.dp` Amber) with floating bordered numeric badge (`#1E2025` bg, `1.dp` Amber border).
- **Footer**: `"30d High: ..."` and `"30d Low: ..."` (`"--"` if no weight data).

## 3. Energy Score Card (`EnergyScoreChartCard` in `EnergyScoreCard.kt`)

Uses `OneUICardPiece(TOP)` and `OneUICardPiece(BOTTOM)` (`energy_score_top`, `energy_score_bottom`).

- **Header (`TOP`)**: `BoltIcon` (`Palette.EnergyScore` `#FCC01E`) + `"Energy Score"` + `SurfacePill` badge `"7d Avg: $avg"` (or `"7d Avg: --"`).
- **Empty State** (when `latestScore == null && validScores.isEmpty()`):
  - Centered clickable box (`120.dp` height): `"No Samsung Health energy score data available."` + underlined/bold `"Tap here to grant permission or sync"` (`#FCC01E`) -> calls `dashboardViewModel.requestEnergyScoreAccess(activity)`.
- **Populated State**:
  - `TOP`: readiness label (`Optimal` `>=80`, `Good` `>=70`, `Fair` `>=60`, `Low` `<60`, or `"Latest"`) + `"$latestScore / 100"` (`28.sp` bold `#FCC01E`).
  - `BOTTOM`: `180.dp` `Canvas` 7-day bar chart (`topMargin = 18.dp`, `labelAreaHeight = 24.dp`):
    - Dashed `1.dp` `CardBorder` guide lines at `100` and `50` with `#636366` `10.dp` labels.
    - 7 equal columns (`EEE` day labels in `#8E8E93`): `#FCC01E` rounded bars (`6.dp` radius, max `24.dp` wide) with bold `#FCC01E` numeric value above each bar, or `4.dp`-tall `CardBorder` placeholder bar for missing days.
