# 03 — App Shell & Overview Screen (`DashboardScreen.kt`)

## 1. Top-Level Navigation Shell

- **Root Entry (`DashboardScreen(activity)`)**:
  - Switches between `AppScreen.MAIN` and `AppScreen.SETTINGS` (`BackHandler` returns from `SETTINGS` to `MAIN` and triggers `refresh()`).
  - Persistent `MAIN` Top Bar (`statusBarsPadding()`, `horizontal = 16.dp, vertical = 8.dp`): `"Chritters Health Vitals"` (`28.sp` Bold, `-0.5.sp` tracking) + `44.dp` `GearIcon` button (`26.dp`) opening Settings.
  - **5-Tab `HorizontalPager`** (`rememberPagerState`) paired with Material 3 `NavigationBar` (`containerColor = Color(0xFF0B0B0C)`):
    - `0` — `OVERVIEW` (`"Overview"`, `OverviewTabIcon`, selected `Color.White`)
    - `1` — `GLUCOSE` (`"Glucose"`, `GlucoseIcon`, selected `Palette.Green` `#22C55E`)
    - `2` — `VITALS` (`"Vitals"`, `HeartIcon`, selected `Palette.Coral` `#EF4444`)
    - `3` — `ACTIVITY` (`"Activity"`, `StepsIcon`, selected `Palette.Steps` `#52D11D`)
    - `4` — `AI_INSIGHTS` (`"AI Insights"`, `AiInsightsIcon`, selected `Color.White`)
    - Unselected tint: `Palette.TextSecondary` (`#8E8E93`); indicator color: `Color.Transparent`.
  - `BackHandler(enabled = pagerState.currentPage != 0)` animates back to Overview (`0`).

## 2. Live Data Overlay (`displaySnapshot`)

- On `ON_RESUME`, `DashboardScreen` calls `refresh()` (`WidgetUpdater.refreshAll(ctx)`) and `dashboardViewModel.fetchEnergyScore()`.
- Listens to `GlucoseUpdateNotifier.updates` to reload `SnapshotStore`.
- Computes `displaySnapshot` in `remember(...)` by overlaying:
  - Live `GdhGlucoseDatabase.observeAll()` points onto `snapshot.glucose` (`SourceKind.GLUCOSE` / `GLUCOSE_DATA_HANDLER`).
  - Live `DashboardViewModel.uiState.liveHeartRate` onto `snapshot.heart.latestBpm` (`SourceTag(SourceKind.SAMSUNG, "Wear OS Live")`).
- Maintains persistent `previousHrZone` across tab switches via `HeartRateZoneCalculator.evaluate(..., previousZone = previousHrZone)`, resetting when `userAgeYears` changes.

## 3. Overview Tab (`LiveDataSection`)

- Rendered inside a single full-height `OneUICard` (`padding(start=16.dp, end=16.dp, top=4.dp, bottom=12.dp)`).
- Card Title: `"Live Data"` (or `"Live Data (updated ${Format.timeSmart(fetchedAtMs)})"` when `showSyncTimestamps == true`).
- Contains a vertical `Column(Modifier.fillMaxSize())` of **10 equal-weight (`Modifier.weight(1f)`) `MetricRow` items**, each clickable to navigate directly to its detail tab and card:

| # | Label | Icon & Color | Value Format (V1 Fallback if null) | Target Tab & Index |
|---|---|---|---|---|
| 1 | `Energy Score` | `BoltIcon` `#FCC01E` | `"$score / 100"` (`"84 / 100"`) | `ACTIVITY` -> `ENERGY_SCORE` (`2`) |
| 2 | `Blood Glucose` | `GlucoseIcon` `#22C55E` | `Format.glucose(...)` (`"-- mg/dL"`) | `GLUCOSE` -> `BLOOD_GLUCOSE` (`0`) |
| 3 | `Heart Rate` | `HeartIcon` `#EF4444` | `"$bpm bpm"` (`"85 bpm"`) + `offWristBadge` | `VITALS` -> `HEART_RATE` (`1`) |
| 4 | `Stress` | `StressIcon` tier color | `StressTier.label` or `"--"` + `offWristBadge` | `VITALS` -> `LIVE_STRESS` (`2`) |
| 5 | `Skin Temp` | `ThermometerIcon` `#FF9500` | `"%.1f °F"` (`"-- °F"`) + `offWristBadge` | `VITALS` -> `SKIN_TEMP` (`3`) |
| 6 | `Steps` | `StepsIcon` `#52D11D` | `"$steps / $goal"` + `6.dp` progress bar (`73`) | `ACTIVITY` -> `ACTIVITY_MOVEMENT` (`0`) |
| 7 | `Sleep` | `SleepIcon` `#3B82F6` | `Format.duration(asleepMin)` (`"6h 30m"`) | `VITALS` -> `SLEEP_RECOVERY` (`0`) |
| 8 | `SpO2` | `Spo2Icon` `#06B6D4` | `"$spo2Val%"` (`"97%"`) | `VITALS` -> `SLEEP_RECOVERY` (`0`) |
| 9 | `Weight` | `WeightIcon` `#7C4DFF` | `Format.weight(...)` (`"265.2 lbs"`) | `ACTIVITY` -> `WEIGHT_TREND` (`1`) |
| 10 | `Calories` | `FlameIcon` `#FFF176` | `"${Format.int(totCal)} kcal"` (`"59 kcal"`) | `ACTIVITY` -> `ACTIVITY_MOVEMENT` (`0`) |

### Row Details & Badges
- **`MetricRow` anatomy**: `28.dp` icon box + `12.dp` spacer + bold `19.sp` white title (with optional inline `titleBadge`) + right-aligned `19.sp` bold colored value + optional `subtitleContent` (used by Steps for its `6.dp` pill progress bar on `Palette.Track`).
- **`offWristBadge`**: shown on `Heart Rate`, `Stress`, and `Skin Temp` whenever `!uiState.isWatchOnWrist`. Rounded pill `#4A1818` background, `#FF5252` bold `10.5.sp` text `"Off-Wrist"`.
- **Stress staleness rule in Overview**: `isExtendedStale` is true when `!isWatchOnWrist` and `now - watchLastUpdated > 2 * 3600 * 1000L`; if stale or `hrvRmssdMs <= 0`, shows `"--"` in `Palette.TextSecondary`.
- **`navigateToTabAndCard(targetTab, targetCardId)`**: launches coroutine calling `pagerState.animateScrollToPage(targetTab.ordinal)` and `targetListState.animateScrollToItem(targetIndex)` (for Glucose `BLOOD_GLUCOSE=0`, `GLUCOSE_ANALYTICS=2`; Vitals `SLEEP_RECOVERY=0`, `HEART_RATE=1`, `LIVE_STRESS=2`, `SKIN_TEMP=3`; Activity `ACTIVITY_MOVEMENT=0`, `WEIGHT_TREND=1`, `ENERGY_SCORE=2`).
