# 01 — Theme, Palette, Cards, Icons & Formatters

## 1. Theme & Dynamic Accent (`MainActivity.kt`, `Palette.kt`, `res/values/`)

- **`Theme.HealthVitals`** (`themes.xml`): `android:Theme.Material.NoActionBar` with window/status/navigation bar `#121417`. `MainActivity` calls `enableEdgeToEdge()`.
- **`HealthVitalsTheme`** (`MainActivity.kt`): Material 3 `darkColorScheme`:
  - `background = Palette.BgOuter` (`#000000`), `surface = Palette.Card` (`#141416`), `onBackground/onSurface = Palette.TextPrimary` (`#FFFFFF`).
  - `primary` updates live via `SettingsUpdateNotifier.settingsChanged` from `AppPrefs.accentColorIndex`:
    - `0` (Default): `#34C759` Emerald (`onPrimary = Color.Black`)
    - `1`: `#7C4DFF` Purple (`onPrimary = Color.White`)
    - `2`: `#FCC01E` Amber (`onPrimary = Color.Black`)
    - `3`: `#2196F3` Blue (`onPrimary = Color.White`)

### Color Tokens (`Palette.kt`)
| Role | Token | Hex |
|---|---|---|
| Outer Background | `BgOuter` | `#000000` |
| Card Surface | `Card` | `#141416` |
| Card Border / Elevated | `CardBorder`, `SurfaceElevated` | `#1F1F24` |
| Pills / Inputs / Tiles | `SurfacePill`, `PillUnselectedBg` / `InputBg` / `TileBg` | `#1D1D21` / `#16161A` / `#1E2025` |
| Track / Borders | `Track` / `BorderSubtle` / `BorderDark` | `#3A3A3C` / `#3A3A40` / `#2C2C32` |
| Text Hierarchy | `TextPrimary` / `TextSecondary` / `TextTertiary` | `#FFFFFF` / `#8E8E93` / `#636366` |
| Glucose Zones | `ZoneRed`, `ZoneAmber`, `ZoneGreen`, `ZoneYellow` | `#FF593A`, `#FF9F0A`, `#22C55E`, `#FFD60A` |
| Metric Accents | `EnergyScore` / `Glucose` / `HeartRate` / `Steps` | `#FCC01E` / `#22C55E` / `#EF4444` / `#52D11D` |
| Metric Accents (cont.) | `Sleep` / `SpO2` / `Weight` / `Calories` | `#3B82F6` / `#06B6D4` / `#7C4DFF` / `#FFF176` |
| Badge Tints | `GreenBadgeBg` / `RedBadgeBg` / `BlueBadgeBg` | `#0E341B` / `#3B1B1E` / `#152A3F` |
| Alpha Badges | `StepsBadgeBg` / `WeightBadgeBg` / `EnergyScoreBadgeBg` | `0x2652D11D` / `0x267C4DFF` / `0x26FCC01E` |

### Static Shapes (`Palette.kt`)
- `CardShape = RoundedCornerShape(22.dp)`, `MiniTileShape = RoundedCornerShape(14.dp)`, `TileShape = RoundedCornerShape(12.dp)`, `PillShape = RoundedCornerShape(50)`, `BadgeShape = RoundedCornerShape(50)`.

## 2. Shared Card & Badge Primitives (`DashboardScreen.kt`)

### `OneUICardPiece` & `OneUICard`
- Supports segmented `LazyColumn` rendering via `CardPiecePosition { FULL, TOP, MIDDLE, BOTTOM }` so large cards (like Blood Glucose & Glucose Analytics) split across items while drawing a single seamless `1.dp` `#1F1F24` outline and `22.dp` outer corners.
- **Density**: standard (`padding = 18.dp`, `contentSpacing = 12.dp`) vs `compactCardDensity = true` (`padding = 12.dp`, `contentSpacing = 8.dp`). Joined edges (`MIDDLE`/`BOTTOM` top, `TOP`/`MIDDLE` bottom) tighten to `10.dp` (or `6.dp` compact).
- **Header**: optional `titleIcon` + `8.dp` spacer + `title` (`15.sp` Bold white) + right-aligned `headerBadge`.
- **Footer**: when `showSyncTimestamps == true && lastSyncedAtMs > 0L`, renders `"Last sync ${Format.relativeTime(lastSyncedAtMs)}"` (`11.sp` `TextSecondary`).
- `OneUICard` wraps `OneUICardPiece(position = FULL)`.

### `SensorAgePillBadge` & `CircularMetricBadge`
- `SensorAgePillBadge(sensorAgeInfo)`: rounded pill (`badgeBg` fill, `1.dp` `borderColor` stroke), `6.dp` status dot + `fullStatusText` (`11.sp` SemiBold).
- `CircularMetricBadge(bgTint, size = 44.dp)`: circular icon container (`VitalsIcons.kt`).

## 3. Icons (`VitalsIcons.kt` & `res/drawable/`)

- **Vector Drawable Icons**:
  - `GlucoseIcon` (`R.drawable.blood_glucose`), `StepsIcon` (`R.drawable.shoe`, `1.28f` scale), `SleepIcon` (`R.drawable.moon_stars_24px`), `Spo2Icon` (`R.drawable.spo2`), `WeightIcon` (`R.drawable.monitor_weight`), `FlameIcon` (`R.drawable.flame`, `1.25f` scale), `BoltIcon` (`R.drawable.bolt`), `StressIcon` (`R.drawable.ic_stress_head`), `AiInsightsIcon` (`R.drawable.ic_ai_insights`).
- **Custom Canvas / Path Icons** (scaled from 24x24 viewport):
  - `HeartIcon` (filled heart + `BgOuter` ECG line cutout), `ThermometerIcon`, `StopwatchIcon`, `SparkleIcon`, `CheckmarkCircleIcon`, `WarningTriangleIcon`, `RefreshIcon`, `OverviewTabIcon` (2x2 grid), `GlucometerBadgeIcon`, `GearIcon`, `BackArrowIcon`, `DragHandleIcon`, `MoreVertIcon`, `UpArrowIcon`, `DownArrowIcon`.

## 4. Formatting & Sensor Lifespan Rules (`Format.kt`)

- `time(ms)`: `"HH:mm"`; `timeSmart(ms)`: `"HH:mm"` if today, else `"MMM d HH:mm"`; `exactDateTime(ms)`: `"MMM d, yyyy 'at' HH:mm:ss"`.
- `relativeTime(ms)`: `"${sec} secs ago"` (`<60s`), `"${min} mins ago"` (`<60m`), `"${hr} hours ago"` (`<24h`), `"${day} days ago"`.
- `relativeOrDate(ms)`: `"Today"`, `"Yesterday"`, `"${diffDays}d ago"` (`2..6`), else `"MMM d"`.
- `duration(minutes)`: `"${h}h ${m}m"` or `"${m}m"`.
- `glucose(mgdl, useImperial)`: `"${mgdl.toInt()} mg/dL"` or `"%.1f mmol/L"` (`mgdl / 18.016f`).
- `distance(steps, useImperial)`: `"%.1f mi"` (`steps * 0.000473f`) or `"%.1f km"` (`steps * 0.000762f`).
- `weight(kg, useImperial)`: `"%.1f lbs"` (`kg * 2.20462f`) or `"%.1f kg"`.
- `cgmSensorAge(startTimeMs)` (15-day lifespan model):
  - `<= 0L` -> `UNKNOWN`, green `#34C759`, `"Sensor Age active"`
  - `sensorDays < 12` -> `NORMAL`, green `#34C759`, `"Day $sensorDays"`
  - `sensorDays in 12..13` -> `EXPIRING_SOON`, amber `#FF9500`, `"Day $sensorDays · ${remainingHours}h"`
  - `>= 14` -> `CRITICAL`, red `#FF3B30`, `"Day $sensorDays · ${remainingHours}h"`.
