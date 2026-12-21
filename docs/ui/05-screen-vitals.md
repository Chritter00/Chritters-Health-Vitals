# 05 — Vitals Screen & Wear OS UI (`DashboardTab.VITALS` + Wear)

Rendered in `LazyColumn(state = vitalsListState)` with 4 core cards (plus conditional V2 `CyclePhaseCard` when `isCycleTrackingEnabled == true`) separated by `cardSpacing` (`14.dp` standard, `8.dp` compact).

## 1. Sleep & Recovery Card (`SleepRecoveryCard`)

- **Header**: `SleepIcon` + `"Sleep & Recovery"` + `BlueBadgeBg` pill `"● ${score} ${tierLabel}"` (`>=90` Excellent, `>=80` Good, `>=60` Fair, `<60` Needs Attention).
- **Hero Row**: `"Total Sleep"` (`Format.duration(asleepMin)`, `28.sp` `Palette.Blue`) + `"${start} – ${end}"` (`"11:15 PM – 6:45 AM"` fallback when `sleep == null`).
- **Stage Bar & 2x2 Grid**: `12.dp` rounded pill bar + `SleepStageDotItem` legend (`%` of total bed/stage minutes):
  - `Deep` `#5E5CE6` (fallback `103m`), `Light` `#38BDF8` (`163m`), `REM` `#2DD4BF` (`127m`), `Awake` `#F59E0B` (`27m`).
- **Footer**: `"Sleeping HR: ${sleepingHr ?: 58} bpm"` and `"Min SpO2: ${minSpo2 ?: 95}%"`.

## 2. Heart Rate Card (`HeartRateCard`)

- **Header**: `R.drawable.ic_heart_pulse` + `"Heart Rate"` + badge:
  - Live (`isWatchOnWrist && latestBpm > 0`): pulsing `7.dp` green dot (`800ms` reverse tween) + `"Live"` on `GreenBadgeBg`.
  - Off-wrist: `"Off-Wrist"` or `"Off-Wrist • ${relativeTime}"` on `RedBadgeBg`.
- **Hero Row**: `"Current"` / `"Last Reading"` (`"${latestBpm} bpm"`, `28.sp` `Palette.Coral`), center `EcgWaveformSparkline` (`36.dp` height, `75.dp/s` PQRST sweep scaled to animated BPM with R-spike flash at phase `0.39`; flatlines when off-wrist), right `"Range"` (`"$min – $max bpm"`).
- **Dynamic Heart Rate Zones**:
  - Evaluated via `HeartRateZoneCalculator` (Tanaka `HRmax` + Karvonen HRR or `%HRmax` fallback, `3.0 BPM` downward hysteresis).
  - 4 equal-width zone pills (`Resting`, `Light`, `Cardio`, `Peak`; active pill highlighted in `Palette.Coral.copy(alpha = 0.2f)` + `1.5.dp` Coral border).
  - `12.dp` 4-segment indicator track with Coral/white marker dot positioned via `boundaries.progressFraction(bpm, activeZone)`.
  - Labels below: `"Rest X"`, `"Now Y"` (bias-aligned to marker), `"Max Z"`.
- **7-Day Resting Trend**: 7 circular `24.dp` day badges (`M..S`), highlighting today in Coral tint, showing daily resting BPM (`"--"` if missing).

## 3. Live Stress Card (`LiveStressCard` + `LiveStress24hChart.kt`)

- **Container**: `#1C1C1E` `Card`, `22.dp` radius.
- **Header**: `StressIcon` + `"Live Stress"` + tier pill (`High` `#FF6D24`, `Moderate` `#FCC01E`, `Low` `#52D11D`, `Relaxed` `#1E88E5`) or `"Calibrating"` (`#FF9F0A`) if `hrvRmssdMs <= 0` or off-wrist `> 2h`.
- **Readout**: left `"HRV (RMSSD)"` (`"${hrvRmssdMs} ms"`, `28.sp`), right `"Stress Score"` (`"$derivedScore / 100"`, `20.sp`).
- **`LiveStress24hChart` (`150.dp` height)**:
  - Timeline: `uiState.liveStressTimelineHours` (`3h/6h/12h/24h`). Gap limit `15m` (`<=6h`) or `30m` (`>6h`).
  - Buckets (`5m` if `<=6h`, `15m` if `>6h`), 3-point smoothing, never averages or connects across `calculateUnifiedChartGaps` Charging/Off-Wrist bands.
  - Anchors endpoints flush to gap boundaries (within `maxOf(gapLimitMs, 60m)`) and live on-wrist tip to `windowEndMs`.
  - Vertical gradient stroke (`#FF6D24` -> `#FCC01E` -> `#4CD964` -> `#38BDF8`), gridlines at `100/76/56/26/0`, right tier labels, Charging (`#F59E0B` bolt) & Off-Wrist (`#64748B` watch) bands with non-overlapping header badges.
  - Directional pointer gesture yields vertical scroll to `LazyColumn` (`absDy` vs `absDx * 1.25f`) and shows interactive scrub/tap callout (`"Stress X (Tier)"`, `"HRV Y ms • h:mm a"`, or gap span / `"No Reading"`).
- **Footer**: `"Watch Charging"` / `"Off Wrist"` / `"Calibrating"` / `"On Wrist"` + optional `"Last synced X ago"`.

## 4. Skin Temp Live Card (`SkinTempCard` + `SkinTemp24hChart.kt`)

- **Header**: `ThermometerIcon` (`#FF9500`) + `"Skin Temp Live"` + `"Quick Measure"` button (triggers `requestSkinTempMeasurement()` and 45s `"Measuring (Xs)"` countdown).
- **Readout**: `32.sp` `"%.1f°F"` + subtitle from `resolveSkinTempSubtitle`:
  - Charging: `"Watch Charging — paused..."` (`#FF9500`); Off-wrist: `"Off Wrist — paused..."` (`#FF9500`);
  - Delta: `"%+.1f°F vs baseline..."` (`#FF9500` if `> +0.2°F`, `#38BDF8` if `< -0.2°F`, else `TextSecondary`); or `"On Wrist • Establishing baseline..."`.
- **`SkinTemp24hChart` (`150.dp` height)**:
  - Filters `82f..102f`, excludes `3 min` post-wrist-on warmup, `3m`/`10m` buckets, 5-point moving average, dashed `#FF9500` baseline (`Baseline (XX.X°F)`), `±rangeDelta` (`maxOf(0.5f, maxDev * 1.2f)`), warm `#FF9500` / cool `#38BDF8` segments, unified Charging/Off-Wrist gap bands, scrub tooltip (`"%+.1f°F (%.1f°F)"`).

## 5. Conditional Cycle Phase Card (`CyclePhaseCard` — V2, `isCycleTrackingEnabled == true`)

- **Visibility Gate**: Entire slot omitted from `LazyColumn` when `AppPrefs.isCycleTrackingEnabled == false` (`07-cycle-tracking.md`).
- **Header**: Cycle icon + `"Cycle & Phase"` + phase pill (`Menstrual` `#EF4444`, `Follicular` `#3B82F6`, `Ovulation` `#22C55E`, `Luteal` `#FCC01E`).
- **Hero Row**: `"Day $cycleDay of $avgCycleLengthDays"` (`28.sp`), predicted period window (`"Next period: MMM d–d"`), confidence pill (`Estimated` vs `Calibrated`).
- **Progress & Footer**: Segmented cycle phase progress track, latest BBT / overnight skin temp delta vs follicular baseline, and `"Log Cycle"` pill button opening `CycleQuickLogSheet`.

## 6. Wear OS Companion UI (`chrittershealthvitals/.../MainActivity.kt`)

- Uses Wear Material 3 `AppScaffold` + `ScreenScaffold` + `TimeText()` + `ScalingLazyColumn` with rotary scroll (`rotaryScrollable`) on `#000000` background:
  1. `StatusDotItem`: `8.dp` circle (`#52D11D` on-wrist, `#8E8E93` off-wrist).
  2. `HeartRateCard` (`#1C1C1E`, `18.dp` radius): `HeartIcon`, `26.sp` BPM.
  3. `StressHrvCard`: `StressIcon`, tier label or `"Calibrating"` + `"${hrvRmssdMs} ms"`.
  4. `SkinTempCard`: `ThermometerIcon`, `"%.1f°F"` + `"%+.1f°F vs base"`.
  5. Action `Button`: `"Sync Now"` / `"Grant Permissions"` (triggers `SensorStreamService.startService` + `triggerOnDemandSkinTemp`).
  *(Debug-only `DEV DIAGNOSTICS` card excluded.)*
