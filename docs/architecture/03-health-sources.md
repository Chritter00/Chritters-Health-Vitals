# 03 — Health Sources, Watch6 Classic Pipeline & Deduplication

## 1. Repository Fetch & Merging (`HealthDataRepository.kt`)

Queries `SamsungHealthSource` and `HealthConnectSource` in parallel (`coroutineScope { async }`) per metric. Each call is wrapped in `guarded()` (rethrows `CancellationException`, logs non-fatal metric error into `VitalsSnapshot.notes` so one failing API never blanks others). Blood glucose is **never** read from Samsung Health or Health Connect—it is loaded exclusively from `GdhGlucoseDatabase.loadAllAsync()`.

### Carry-Over Rules (`carryOver`)
- If a metric returns `null`, `carryOver` keeps the previous snapshot's value.
- **Day-scoped metrics** (`heart`, `steps`, `calories`) only carry over when `old.fetchedAtMs` and `fresh.fetchedAtMs` fall on the same `LocalDate`.
- **Cross-day metrics** (`glucose`, `sleep`, `spo2`, `weight`) carry over indefinitely until replaced.

### Per-Metric Merging & Deduplication
- **Heart Rate (`mergeHeart`)**:
  - Reads past `7d` from both sources; rejects `bpm !in 31..219`; deduplicates by **30-second bucket** (`timeMs / 30_000L`) into sorted list, then runs `filterAndSmoothHrSamples`:
    - Spike filter: accept if `abs(bpm - lastAcceptedBpm) <= 25`, else require `3` consecutive readings within `15 bpm` of `pendingSpikeBpm`.
    - Smoothing: 5-sample rolling median -> EMA (`alpha = 0.35`, `ema = 0.35 * median + 0.65 * ema`).
  - `bars`: 2-hour slots (`hour / 2`, `0..11`) over today's samples (or last 24h if today empty).
  - `restingBpm` / `dailyMinBpm`: `todaySamples.minOfOrNull { it.min } ?: latest.bpm`. `weeklyResting`: 7-day daily min `minOf { it.min }`. Source tag picks whichever source has newest sample.
- **Steps (`mergeSteps`)**:
  - Picks max between Samsung `StepsType.TOTAL` (`localFilter(dayStart, now)`) and Health Connect `StepsRecord.COUNT_TOTAL` aggregate (all origins).
  - `weeklySteps`: 7 days from `healthConnect.dailyStepsGroupedByPeriod`; today uses `maxOf(hcToday, winner.total)`.
  - `streakDays`: counts consecutive days backwards (starting today if `todaySteps >= stepGoal`, else yesterday) meeting `AppPrefs.stepGoal` (default `5000`).
- **Sleep (`mergeSleep` & `SleepSessionResolver`)**:
  - Reads past `36h`. Groups sessions within `MAX_EPISODE_GAP_MS = 120 * 60_000L` (avoiding mixing origins if primary anchor has stages).
  - Sweeps overlapping stage intervals using `TreeSet<Long>` boundaries (`specificity`: `AWAKE/LIGHT/DEEP/REM = 2` > `SLEEPING = 1`), sums ms before `allocateMinutes()` largest-remainder rounding.
  - `mergeSleep`: if Samsung and HC `endMs` differ by `<= 30 min`, picks whichever `hasStages` (Samsung tie-breaker); else picks later `endMs`. Fills `sleepingHr` and `minSpo2` from whichever source has them.
  - **Sleep Score (`SleepData.calculateScore`, 0–100)**: Duration (`40` pts, peak `465..510m`, `<180m = 0`, `>510m` tapers to `24`) + Stages (`30` pts: Deep `16..25% = 15`, REM `18..26% = 15`; stageless = `20` flat) + Efficiency (`20` pts: `>=96% = 20`, `75..96%` linear, `<75% = 0`) + Latency (`5` pts: `<=10m=5`, `<=20m=4`, `<=35m=2.5`, `<=50m=1`) + Bedtime consistency (`5` pts: `21:30..00:30 = 5`). Tiers: `>=90` Excellent, `>=80` Good, `>=60` Fair, `<60` Needs Attention.
- **SpO2 (`mergeSpo2`)**: reads `24h`, picks later `timeMs` (`SamsungHealthSource` scales `<= 1.0f` by `100f`).
- **Calories (`mergeCalories`)**: `maxOf` for `totalKcal` and `activeKcal` across Samsung `ActivitySummaryType` and HC `AggregateRequest`.
- **Weight (`mergeWeight`)**: reads `30d` (unbounded lookup via `latestHealthConnectWeightTimeMs` for reminder), picks later `timeMs`, merges `series` deduplicated by `timeMs / 60_000L`.

## 2. Samsung Health Data SDK (`SamsungHealthSource.kt`)

- `requiredPermissions`: READ on `HEART_RATE`, `STEPS`, `SLEEP`, `BLOOD_OXYGEN`, `ACTIVITY_SUMMARY`, `BODY_COMPOSITION`.
- **Energy Score**: separate `Permission.of(DataTypes.ENERGY_SCORE, AccessType.READ)`. `getEnergyScoreData()` reads `LocalDateFilter.of(today - 6d, today + 1d)`; maps score `0..100` -> `getReadinessLabel`: `>=80 Optimal`, `>=70 Good`, `>=60 Fair`, `<60 Low`.
- Error classification maps `ResolvablePlatformException` -> `NEEDS_RESOLUTION`; `ERR_INVALID_CALLER` / `ERR_INVALID_PLATFORM_SIGNATURE` / `ERR_ACCESS_CONTROL` -> `DEVELOPER_MODE`.

## 3. Health Connect & 14-Day Backfill (`HealthConnectSource.kt`, `HealthConnectBaselineBackfillManager.kt`)

- `status()`: requires `SDK_AVAILABLE` and `granted.isNotEmpty() && recordMissing.size <= 5` (3000ms timeout); checks `READ_HEALTH_DATA_IN_BACKGROUND`.
- **14-Day HR Baseline Backfill (`perform14DayHcBaselineBackfill`)**:
  - Runs once on `MainActivity.onCreate` / `SettingsViewModel.checkHealthConnectStatus()` when `isHcHrBaselineBackfilled == false` and HC `status == OK`.
  - Reads `HeartRateRecord` + `RestingHeartRateRecord` (`35..180 bpm`), excluding samples overlapping `ExerciseSessionRecord` or high-step intervals (`>= 30 steps/min`, `>= 50 steps`, or `>= 30` zero-duration, padded `+120s`).
  - Seeds personal `meanHr` and `stdHr` (`min floor 2.0`) immediately into `stress_readings` (`rmssdMs = 0`) while preserving any existing live watch `rmssdMs > 0` rows.

## 4. Watch6 Classic Live Pipeline (`SensorStreamService.kt` & `StressMapper.kt`)

- **Wear Sensors**:
  - `HEART_RATE_CONTINUOUS` (fallback `HEART_RATE`) provides `HEART_RATE`, `HEART_RATE_STATUS` (`-3` = off-wrist, `1` = valid), `IBI_LIST`, `IBI_STATUS_LIST` (`0` = valid, `300..2000ms`).
  - HR spike/median/EMA filtering mirrors phone (`25 bpm` jump / `3` confirmation beats, 5-sample median, EMA `alpha = 0.35`), emits to state/buffer on first BPM, `>= 3 bpm` shift, or `>= 2000ms`.
  - Skin Temp duty cycle: every `15 min` (`900_000ms`) runs a `45s` window (`SKIN_TEMPERATURE_ON_DEMAND` -> `SKIN_TEMPERATURE` -> `SKIN_TEMPERATURE_CONTINUOUS`), flushes every `5s` until `2` valid readings (`status == 0`, `tempC in 20..45°C`), converts to `°F`, updates EMA baseline (`0.1 * tempF + 0.9 * saved` in `skin_temp_prefs`), labels `Warming up (+>=0.3°F)` / `Cooling down (<=-0.3°F)` / `Steady`.
- **On-Wrist & Motion Gate**:
  - `rawIsOnWrist = rawAndroidOnWrist (TYPE_LOW_LATENCY_OFFBODY_DETECT == 1f) && rawSamsungOnWrist (hrStatus != -3)`. Off-wrist requires `7_000ms` debounce before stopping trackers.
  - Motion gate (`isMotionActiveInWindow`) discards 60s stress IBI window if a step occurred in last `60s` or accelerometer magnitude `stdDev > 1.2` (`>= 10` samples).
- **4-Step Z-Score Stress Pipeline (`StressMapper.kt`)**:
  1. `cleanIbiStream`: filters `300..2000ms`, drops beats deviating `> 20%` from 5-beat surrounding median.
  2. `computeCoreMetrics`: requires `N >= 10`; `hr = 60000 / meanIbi`, `rmssd = sqrt(mean(diff^2))`, `lnRmssd = ln(rmssd)`.
  3. `computeBaselineStats` (14d clean awake resting, `is_on_wrist=1 && is_charging=0`): computes personal `meanHr/stdHr` (`floor 2.0`, default `68.0/8.0`) immediately; keeps `meanLnRmssd/stdLnRmssd` on defaults (`3.7/0.4`, `floor 0.15`) until `>= 3` distinct calendar days of watch `rmssdMs > 0` exist.
  4. `calculateZScoreStress`: `zHrv = (meanLnRmssd - lnRmssd) / effectiveStdLnRmssd`, `zHr = (hr - meanHr) / effectiveStdHr`, `zStress = 0.6 * zHrv + 0.4 * zHr`, `score = round(50 + 20 * zStress).coerceIn(0, 100)`. Tiers: `0..25` Relaxed, `26..55` Low, `56..75` Moderate, `76..100` High.
- **Phone-Side Stress Recomputation (`WatchVitalsRepository`)**: recomputes 24h `stress_readings` against updated 14d baseline on new HRV packet, updates `device_status_intervals` on wrist/charging transitions, throttles live HR updates (`>= 3 bpm`, `>= 2000ms`, or `!isOnWrist`).

## 5. Heart Rate Zones (`HeartRateZoneCalculator` in `HealthModels.kt`)

- `tanakaHrMax(age)` = `208.0 - 0.7 * (age ?: 30)`.
- If valid `restingBpm` (direct or 7d weekly avg `< hrMax`), uses **Karvonen HRR**: Light `rhr + 0.40*hrr`, Cardio `rhr + 0.60*hrr`, Peak `rhr + 0.85*hrr`. Otherwise **Tanaka `%HRmax`**: `0.50`, `0.70`, `0.85` of `hrMax`.
- **Hysteresis**: upgrades immediately; downgrading requires dropping `>= 3.0 BPM` below current zone's lower boundary (`HYSTERESIS_BPM = 3.0`), stepping down one zone at a time.
