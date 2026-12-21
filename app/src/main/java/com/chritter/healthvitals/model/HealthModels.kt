package com.chritter.healthvitals.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.chritter.healthvitals.ui.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** Which API produced a value. */
enum class SourceKind(val label: String) {
    SAMSUNG("Samsung Health SDK"),
    HEALTH_CONNECT("Health Connect"),
    GLUCO_DATA_HANDLER("GlucoDataHandler")
}

/** Source API + the app package(s) the data originated from (for the debug view). */
@Immutable
data class SourceTag(val kind: SourceKind, val origin: String?)

// ---- Raw per-source readings (what a HealthSource returns) -------------------------------

@Immutable
data class GlucosePoint(val timeMs: Long, val mgdl: Float, val isGdh: Boolean = false)

@Immutable
data class GlucoseThresholds(
    val urgentLow: Float = 60f,
    val targetLow: Float = 70f,
    val targetHigh: Float = 180f,
    val veryHigh: Float = 250f
)

@Immutable
data class GlucoseZoneMeta(
    val color: Color,
    val colorInt: Int,
    val label: String,
    val badgeBg: Color,
    val badgeBorder: Color
)

fun getZoneMeta(mgdl: Float, thresholds: GlucoseThresholds = GlucoseThresholds()): GlucoseZoneMeta {
    return when {
        mgdl > thresholds.veryHigh -> GlucoseZoneMeta(
            color = Palette.ZoneRed,
            colorInt = 0xFFFF453A.toInt(),
            label = "Very high",
            badgeBg = Color(0x29FF453A),
            badgeBorder = Color(0x4DFF453A)
        )
        mgdl > thresholds.targetHigh -> GlucoseZoneMeta(
            color = Palette.ZoneAmber,
            colorInt = 0xFFFF9F0A.toInt(),
            label = "Elevated",
            badgeBg = Color(0x29FF9F0A),
            badgeBorder = Color(0x4DFF9F0A)
        )
        mgdl >= thresholds.targetLow -> GlucoseZoneMeta(
            color = Palette.ZoneGreen,
            colorInt = 0xFF30D158.toInt(),
            label = "In Range",
            badgeBg = Color(0x2930D158),
            badgeBorder = Color(0x4730D158)
        )
        mgdl >= thresholds.urgentLow -> GlucoseZoneMeta(
            color = Palette.ZoneYellow,
            colorInt = 0xFFFFD60A.toInt(),
            label = "Low warning",
            badgeBg = Color(0x29FFD60A),
            badgeBorder = Color(0x4DFFD60A)
        )
        else -> GlucoseZoneMeta(
            color = Palette.ZoneRed,
            colorInt = 0xFFFF453A.toInt(),
            label = "Urgent low",
            badgeBg = Color(0x2EFF453A),
            badgeBorder = Color(0x59FF453A)
        )
    }
}

@Immutable
data class TirStats(
    val inRangePct: Int,
    val veryHighPct: Int,
    val highPct: Int,
    val lowPct: Int,
    val urgentLowPct: Int,
    val avgMgdl: Int,
    val gmi: Float,
    val cvPct: Int,
    val totalCount: Int = 0
) {
    val isEmpty: Boolean get() = totalCount == 0 || (avgMgdl == 0 && inRangePct == 0 && veryHighPct == 0 && highPct == 0 && lowPct == 0 && urgentLowPct == 0)

    companion object {
        val EMPTY = TirStats(0, 0, 0, 0, 0, 0, 0f, 0, 0)
    }
}

enum class ChartWindow(val hours: Int, val label: String) {
    W_3H(3, "3h"),
    W_6H(6, "6h"),
    W_12H(12, "12h"),
    W_24H(24, "24h");

    companion object {
        fun fromHours(hours: Int): ChartWindow = entries.firstOrNull { it.hours == hours } ?: W_24H
    }
}

enum class AnalyticsWindow(val hours: Int, val label: String) {
    W_7D(168, "7d"),
    W_14D(336, "14d"),
    W_30D(720, "30d"),
    W_90D(2160, "90d");

    companion object {
        fun fromHours(hours: Int): AnalyticsWindow = entries.firstOrNull { it.hours == hours } ?: W_7D
    }
}

@Immutable
data class GlucoseChartData(
    val window: ChartWindow,
    val series: List<GlucosePoint>,
    val endMs: Long,
    val thresholds: GlucoseThresholds = GlucoseThresholds(),
    val maxGlucose: Float = 250f
) {
    val isEmpty: Boolean get() = series.isEmpty()
}

@Immutable
data class GlucoseAnalytics(
    val window: AnalyticsWindow,
    val tirStats: TirStats = TirStats.EMPTY,
    val insightsStats: GlucoseInsightsStats = GlucoseInsightsStats.EMPTY
) {
    val isEmpty: Boolean get() = tirStats.isEmpty && insightsStats.isEmpty
}

@Immutable
data class DailyEnergyScore(
    val date: LocalDate,
    val score: Int?
)

enum class DashboardCardId(val id: String, val title: String) {
    LIVE_STRESS("live_stress", "Live Stress"),
    SKIN_TEMP("skin_temp", "Skin Temp (Continuous)"),
    LIVE_DATA("live_data", "Live Data"),
    BLOOD_GLUCOSE("blood_glucose", "Blood Glucose"),
    GLUCOSE_ANALYTICS("glucose_analytics", "Time In Range & Glucose Insights"),
    SLEEP_RECOVERY("sleep_recovery", "Sleep & Recovery"),
    HEART_RATE("heart_rate", "Heart Rate"),
    ACTIVITY_MOVEMENT("activity_movement", "Activity & Movement"),
    WEIGHT_TREND("weight_trend", "Weight Trend"),
    ENERGY_SCORE("energy_score", "Energy Score");

    companion object {
        val DEFAULT_ORDER = entries.map { it.id }
        fun fromId(id: String): DashboardCardId? = when (id) {
            "time_in_range", "glucose_insights" -> GLUCOSE_ANALYTICS
            else -> entries.find { it.id == id }
        }
    }
}

@Immutable
data class GlucoseInsightsStats(
    val avgMgdl: Float,
    val gmi: Float,
    val cvPct: Float,
    val lowestMgdl: Float,
    val highestMgdl: Float,
    val stdDevMgdl: Float,
    val count: Int
) {
    val isEmpty: Boolean get() = count == 0 || avgMgdl <= 0f
    val isStable: Boolean get() = cvPct <= 36f

    companion object {
        val EMPTY = GlucoseInsightsStats(0f, 0f, 0f, 0f, 0f, 0f, 0)
    }
}

@Immutable
data class GlucoseData(val series: List<GlucosePoint>, val source: SourceTag) {
    fun latest(): GlucosePoint? = series.filter { it.mgdl > 0f && it.timeMs > 0L }.maxByOrNull { it.timeMs }

    fun trendArrow(): String {
        val lat = latest() ?: return "→"
        val sorted = series.filter { it.mgdl > 0f && it.timeMs > 0L }.sortedBy { it.timeMs }
        if (sorted.size < 2) return "→"
        val targetTime = lat.timeMs - 15 * 60 * 1000L
        val prevPt = sorted.minByOrNull { abs(it.timeMs - targetTime) } ?: sorted[sorted.size - 2]
        val delta = lat.mgdl - prevPt.mgdl
        return when {
            delta >= 18f -> "↑↑"
            delta >= 7f -> "↗"
            delta <= -18f -> "↓↓"
            delta <= -7f -> "↘"
            else -> "→"
        }
    }

    fun calculateInsights(timeframeHours: Int = 168, nowMs: Long = System.currentTimeMillis()): GlucoseInsightsStats {
        val validSeries = series.filter { it.mgdl > 0f && it.timeMs > 0L }.sortedBy { it.timeMs }
        if (validSeries.isEmpty()) return GlucoseInsightsStats.EMPTY
        val maxMs = validSeries.maxOf { it.timeMs }
        val anchorMs = maxOf(nowMs, maxMs)
        val cutoffMs = if (timeframeHours > 0) anchorMs - timeframeHours * 3600_000L else 0L
        val windowPts = if (timeframeHours > 0) validSeries.filter { it.timeMs in cutoffMs..anchorMs } else validSeries
        if (windowPts.isEmpty()) return GlucoseInsightsStats.EMPTY

        val n = windowPts.size
        val sum = windowPts.fold(0f) { acc, p -> acc + p.mgdl }
        val avg = sum / n
        val gmi = 3.31f + 0.02392f * avg
        val variance = windowPts.fold(0f) { acc, p -> acc + (p.mgdl - avg) * (p.mgdl - avg) } / n
        val stdDev = Math.sqrt(variance.toDouble()).toFloat()
        val cv = if (avg > 0f) (stdDev / avg) * 100f else 0f
        val lowest = windowPts.minOf { it.mgdl }
        val highest = windowPts.maxOf { it.mgdl }

        return GlucoseInsightsStats(
            avgMgdl = avg,
            gmi = gmi,
            cvPct = cv,
            lowestMgdl = lowest,
            highestMgdl = highest,
            stdDevMgdl = stdDev,
            count = n
        )
    }

    fun calculateTirStats(
        thresholds: GlucoseThresholds = GlucoseThresholds(),
        timeframeHours: Int = 168,
        nowMs: Long = System.currentTimeMillis()
    ): TirStats {
        val validSeries = series.filter { it.mgdl > 0f && it.timeMs > 0L }.sortedBy { it.timeMs }
        if (validSeries.isEmpty()) {
            return TirStats.EMPTY
        }
        val maxMs = validSeries.maxOf { it.timeMs }
        val anchorMs = maxOf(nowMs, maxMs)
        val cutoffMs = if (timeframeHours > 0) anchorMs - timeframeHours * 3600_000L else 0L
        val windowPts = if (timeframeHours > 0) validSeries.filter { it.timeMs in cutoffMs..anchorMs } else validSeries
        if (windowPts.isEmpty()) {
            return TirStats.EMPTY
        }

        // O(N) deduplication (windowPts is already sorted ascending by timeMs)
        val pts = ArrayList<GlucosePoint>(windowPts.size)
        for (p in windowPts) {
            if (pts.isNotEmpty() && (p.timeMs - pts.last().timeMs) < 30_000L) {
                if (p.timeMs > pts.last().timeMs) pts[pts.lastIndex] = p
            } else {
                pts += p
            }
        }

        val n = pts.size
        var vh = 0; var h = 0; var t = 0; var l = 0; var ul = 0
        var sum = 0f
        for (p in pts) {
            sum += p.mgdl
            when {
                p.mgdl > thresholds.veryHigh -> vh++
                p.mgdl > thresholds.targetHigh -> h++
                p.mgdl >= thresholds.targetLow -> t++
                p.mgdl >= thresholds.urgentLow -> l++
                else -> ul++
            }
        }
        val avg = sum / n
        val pVH = Math.round((vh.toFloat() / n) * 100)
        val pH = Math.round((h.toFloat() / n) * 100)
        val pL = Math.round((l.toFloat() / n) * 100)
        val pUL = Math.round((ul.toFloat() / n) * 100)
        val pT = (100 - (pVH + pH + pL + pUL)).coerceAtLeast(0)

        val gmi = 3.31f + 0.02392f * avg
        val variance = pts.fold(0f) { acc, p -> acc + (p.mgdl - avg) * (p.mgdl - avg) } / n
        val stdDev = Math.sqrt(variance.toDouble()).toFloat()
        val cv = if (avg > 0) Math.round((stdDev / avg) * 100) else 0

        return TirStats(
            inRangePct = pT,
            veryHighPct = pVH,
            highPct = pH,
            lowPct = pL,
            urgentLowPct = pUL,
            avgMgdl = Math.round(avg),
            gmi = (Math.round(gmi * 10f) / 10f),
            cvPct = cv,
            totalCount = n
        )
    }
}

@Immutable
data class HrSample(val timeMs: Long, val bpm: Int, val min: Int, val max: Int)

@Immutable
data class HrRaw(val samples: List<HrSample>, val source: SourceTag)

@Immutable
data class StepsRaw(val total: Long, val source: SourceTag)

// ---- Merged, display-ready data (what widgets / UI consume) --------------------------------

/** One 2-hour bar. slot = local hour / 2 (0..11). */
@Immutable
data class HrBar(val slot: Int, val min: Int, val max: Int)

@Immutable
data class HrDailyTrend(val dayLabel: String, val restingBpm: Int?)

@Immutable
data class HeartRateData(
    val latestBpm: Int,
    val latestTimeMs: Long,
    val avgBpm: Int,
    val sampleCount: Int,
    val bars: List<HrBar>,
    val source: SourceTag,
    val restingBpm: Int? = null,
    val dailyMinBpm: Int? = null,
    val dailyMaxBpm: Int? = null,
    val weeklyResting: List<HrDailyTrend> = emptyList()
)

enum class HeartRateZone(val index: Int, val label: String) {
    RESTING(0, "Resting"),
    LIGHT(1, "Light"),
    CARDIO(2, "Cardio"),
    PEAK(3, "Peak")
}

enum class HeartRateZoneMethod {
    KARVONEN_HRR,
    TANAKA_PCT_HRMAX
}

@Immutable
data class HeartRateZoneBoundaries(
    val ageYears: Int,
    val hrMaxBpm: Double,
    val restingBpm: Double?,
    val method: HeartRateZoneMethod,
    val floorBpm: Double,
    val lightThresholdBpm: Double,
    val cardioThresholdBpm: Double,
    val peakThresholdBpm: Double
) {
    /** Returns the lower BPM boundary of [zone]. */
    fun thresholdFor(zone: HeartRateZone): Double = when (zone) {
        HeartRateZone.RESTING -> floorBpm
        HeartRateZone.LIGHT -> lightThresholdBpm
        HeartRateZone.CARDIO -> cardioThresholdBpm
        HeartRateZone.PEAK -> peakThresholdBpm
    }

    /**
     * Maps [bpm] onto `[0f, 1f]` piecewise-linearly across 4 equal-width zone segments
     * matching the 4 zone pills (`[0, 0.25)` Resting, `[0.25, 0.50)` Light, `[0.50, 0.75)` Cardio,
     * `[0.75, 1.0]` Peak). When [activeZone] is provided (for instance when held by hysteresis),
     * clamps the fraction inside that zone's segment so the dot stays aligned under its pill.
     */
    fun progressFraction(bpm: Double, activeZone: HeartRateZone? = null): Float {
        val raw = when {
            bpm <= floorBpm -> 0f
            bpm < lightThresholdBpm -> {
                val span = (lightThresholdBpm - floorBpm).coerceAtLeast(1.0)
                (((bpm - floorBpm) / span) * 0.25).toFloat()
            }
            bpm < cardioThresholdBpm -> {
                val span = (cardioThresholdBpm - lightThresholdBpm).coerceAtLeast(1.0)
                (0.25 + ((bpm - lightThresholdBpm) / span) * 0.25).toFloat()
            }
            bpm < peakThresholdBpm -> {
                val span = (peakThresholdBpm - cardioThresholdBpm).coerceAtLeast(1.0)
                (0.50 + ((bpm - cardioThresholdBpm) / span) * 0.25).toFloat()
            }
            else -> {
                val span = (hrMaxBpm - peakThresholdBpm).coerceAtLeast(1.0)
                (0.75 + (((bpm - peakThresholdBpm) / span).coerceIn(0.0, 1.0)) * 0.25).toFloat()
            }
        }.coerceIn(0f, 1f)

        if (activeZone == null) return raw
        val segStart = activeZone.index * 0.25f
        val segEnd = (activeZone.index + 1) * 0.25f
        return raw.coerceIn(segStart, segEnd)
    }
}

@Immutable
data class HeartRateZoneResult(
    val zone: HeartRateZone,
    val boundaries: HeartRateZoneBoundaries,
    val intensityPct: Double
)

/**
 * Computes dynamic heart rate zones using Tanaka HRmax (`208.0 - 0.7 * age`) and Karvonen
 * Heart Rate Reserve (`(bpm - rhr) / (hrMax - rhr)`), falling back to Tanaka `%HRmax` when
 * no valid resting heart rate is available, with a 3.0 BPM anti-flicker hysteresis buffer.
 */
object HeartRateZoneCalculator {
    const val DEFAULT_AGE_YEARS = 30
    const val HYSTERESIS_BPM = 3.0

    fun tanakaHrMax(ageYears: Int?): Double {
        val effectiveAge = ageYears?.takeIf { it > 0 } ?: DEFAULT_AGE_YEARS
        return 208.0 - (0.7 * effectiveAge)
    }

    /**
     * Resolves a valid resting heart rate (`> 0` and `< hrMaxBpm`) from [HeartRateData.restingBpm],
     * falling back to the latest 7-day resting average from [HeartRateData.weeklyResting].
     */
    fun resolveRestingBpm(heart: HeartRateData?, hrMaxBpm: Double): Double? {
        if (heart == null) return null
        val direct = heart.restingBpm?.takeIf { it > 0 && it < hrMaxBpm }?.toDouble()
        if (direct != null) return direct
        val weeklyAvg = heart.weeklyResting
            .mapNotNull { it.restingBpm?.takeIf { bpm -> bpm > 0 } }
            .takeIf { it.isNotEmpty() }
            ?.average()
        return weeklyAvg?.takeIf { it > 0.0 && it < hrMaxBpm }
    }

    fun computeBoundaries(ageYears: Int?, restingBpm: Double?): HeartRateZoneBoundaries {
        val effectiveAge = ageYears?.takeIf { it > 0 } ?: DEFAULT_AGE_YEARS
        val hrMax = tanakaHrMax(effectiveAge)
        val validResting = restingBpm?.takeIf { it > 0.0 && it < hrMax }

        return if (validResting != null) {
            val hrr = hrMax - validResting
            HeartRateZoneBoundaries(
                ageYears = effectiveAge,
                hrMaxBpm = hrMax,
                restingBpm = validResting,
                method = HeartRateZoneMethod.KARVONEN_HRR,
                floorBpm = validResting,
                lightThresholdBpm = validResting + 0.40 * hrr,
                cardioThresholdBpm = validResting + 0.60 * hrr,
                peakThresholdBpm = validResting + 0.85 * hrr
            )
        } else {
            val light = 0.50 * hrMax
            HeartRateZoneBoundaries(
                ageYears = effectiveAge,
                hrMaxBpm = hrMax,
                restingBpm = null,
                method = HeartRateZoneMethod.TANAKA_PCT_HRMAX,
                floorBpm = (0.30 * hrMax).coerceAtMost(light - 10.0),
                lightThresholdBpm = light,
                cardioThresholdBpm = 0.70 * hrMax,
                peakThresholdBpm = 0.85 * hrMax
            )
        }
    }

    fun computeBoundaries(ageYears: Int?, heart: HeartRateData?): HeartRateZoneBoundaries {
        val hrMax = tanakaHrMax(ageYears)
        return computeBoundaries(ageYears = ageYears, restingBpm = resolveRestingBpm(heart, hrMax))
    }

    fun classifyRaw(currentBpm: Double, boundaries: HeartRateZoneBoundaries): HeartRateZone {
        return when {
            currentBpm >= boundaries.peakThresholdBpm -> HeartRateZone.PEAK
            currentBpm >= boundaries.cardioThresholdBpm -> HeartRateZone.CARDIO
            currentBpm >= boundaries.lightThresholdBpm -> HeartRateZone.LIGHT
            else -> HeartRateZone.RESTING
        }
    }

    fun classifyWithHysteresis(
        currentBpm: Double,
        boundaries: HeartRateZoneBoundaries,
        previousZone: HeartRateZone?
    ): HeartRateZone {
        val raw = classifyRaw(currentBpm, boundaries)
        if (previousZone == null || raw.index >= previousZone.index) {
            return raw
        }

        var active: HeartRateZone = previousZone
        while (active.index > raw.index) {
            val lowerBoundary = boundaries.thresholdFor(active)
            if (currentBpm <= lowerBoundary - HYSTERESIS_BPM) {
                active = HeartRateZone.entries[active.index - 1]
            } else {
                break
            }
        }
        return active
    }

    fun evaluate(
        currentBpm: Double,
        ageYears: Int?,
        restingBpm: Double?,
        previousZone: HeartRateZone? = null
    ): HeartRateZoneResult {
        val boundaries = computeBoundaries(ageYears = ageYears, restingBpm = restingBpm)
        val zone = classifyWithHysteresis(currentBpm, boundaries, previousZone)
        val intensity = when (boundaries.method) {
            HeartRateZoneMethod.KARVONEN_HRR -> {
                val rhr = boundaries.restingBpm ?: 0.0
                val hrr = (boundaries.hrMaxBpm - rhr).coerceAtLeast(1.0)
                ((currentBpm - rhr) / hrr) * 100.0
            }
            HeartRateZoneMethod.TANAKA_PCT_HRMAX -> {
                (currentBpm / boundaries.hrMaxBpm.coerceAtLeast(1.0)) * 100.0
            }
        }
        return HeartRateZoneResult(
            zone = zone,
            boundaries = boundaries,
            intensityPct = intensity
        )
    }

    fun evaluate(
        currentBpm: Double,
        ageYears: Int?,
        heart: HeartRateData?,
        previousZone: HeartRateZone? = null
    ): HeartRateZoneResult {
        val hrMax = tanakaHrMax(ageYears)
        return evaluate(
            currentBpm = currentBpm,
            ageYears = ageYears,
            restingBpm = resolveRestingBpm(heart, hrMax),
            previousZone = previousZone
        )
    }
}

@Immutable
data class DayStepCount(val dayLabel: String, val steps: Long, val metGoal: Boolean)

@Immutable
data class StepsData(
    val total: Long,
    val samsungTotal: Long?,
    val healthConnectTotal: Long?,
    val source: SourceTag,
    val weeklySteps: List<DayStepCount> = emptyList(),
    val streakDays: Int = 0
)

@Immutable
data class SleepData(
    val startMs: Long,
    val endMs: Long,
    val asleepMin: Long,
    val awakeMin: Long,
    val lightMin: Long,
    val deepMin: Long,
    val remMin: Long,
    val hasStages: Boolean,
    val source: SourceTag,
    val sleepingHr: Int? = null,
    val minSpo2: Float? = null,
    val qualityScore: Int? = null,
    val latencyMin: Long = 0L
) {
    val totalBedMin: Long get() = asleepMin + awakeMin

    fun resolvedScore(zone: ZoneId = ZoneId.systemDefault()): Int =
        qualityScore ?: calculateScore(zone)

    fun qualityLabel(zone: ZoneId = ZoneId.systemDefault()): String {
        val score = resolvedScore(zone)
        return "$score ${tierLabel(score)}"
    }

    private fun calculateScore(zone: ZoneId = ZoneId.systemDefault()): Int {
        if (asleepMin <= 0) return 0

        // 1. Duration (40 pts max): peaks around 7h 45m - 8h 30m (465..510 min)
        val durScore = when {
            asleepMin in 465..510 -> {
                // Smooth peak: 480..500 = 40, slight taper toward edges
                if (asleepMin in 475..500) 40f else 39f
            }
            asleepMin < 465 -> {
                // 420 -> ~34, 360 -> ~25, 300 -> ~16, 240 -> ~8, <180 -> 0
                ((asleepMin - 180f) / (465f - 180f)).coerceIn(0f, 1f) * 39f
            }
            else -> {
                // Gentle oversleep penalty above 510 min (540 -> ~36, 600 -> ~30, 660+ -> ~24)
                val over = (asleepMin - 510f).coerceAtMost(180f)
                (39f - (over / 180f) * 15f).coerceAtLeast(24f)
            }
        }

        // 2. Stage architecture: Deep & REM balance (30 pts max)
        val stageScore = if (hasStages) {
            val deepPct = deepMin.toFloat() / asleepMin * 100f
            val remPct = remMin.toFloat() / asleepMin * 100f

            // Optimal Deep: 16..25% -> 15 pts; mild penalty outside
            val deepPts = when {
                deepPct in 16f..25f -> 15f
                deepPct < 16f -> (deepPct / 16f).coerceIn(0f, 1f) * 15f
                else -> (15f - ((deepPct - 25f) / 15f).coerceIn(0f, 1f) * 4f).coerceAtLeast(10f)
            }

            // Optimal REM: 18..26% -> 15 pts; mild penalty outside
            val remPts = when {
                remPct in 18f..26f -> 15f
                remPct < 18f -> (remPct / 18f).coerceIn(0f, 1f) * 15f
                else -> (15f - ((remPct - 26f) / 15f).coerceIn(0f, 1f) * 4f).coerceAtLeast(10f)
            }

            deepPts + remPts
        } else {
            // Stageless sleep cannot peg at 100
            20f
        }

        // 3. Sleep efficiency / awake time penalty (20 pts max)
        val bedMin = totalBedMin.coerceAtLeast(asleepMin)
        val efficiency = if (bedMin > 0) asleepMin.toFloat() / bedMin else 1f
        val efficiencyScore = when {
            efficiency >= 0.96f -> 20f
            efficiency >= 0.75f -> ((efficiency - 0.75f) / (0.96f - 0.75f)) * 20f
            else -> 0f
        }

        // 4. Latency & bedtime consistency (10 pts max)
        val latencyPts = when {
            latencyMin <= 10L -> 5f
            latencyMin <= 20L -> 4f
            latencyMin <= 35L -> 2.5f
            latencyMin <= 50L -> 1f
            else -> 0f
        }

        val consistencyPts = if (startMs > 0L) {
            val startLocal = Instant.ofEpochMilli(startMs).atZone(zone).toLocalTime()
            val minuteOfDay = startLocal.hour * 60 + startLocal.minute
            // Normalize around midnight: 21:30..00:30 = optimal (5 pts)
            val minsFromMidnight = if (minuteOfDay >= 12 * 60) minuteOfDay - 24 * 60 else minuteOfDay
            when {
                minsFromMidnight in -150..30 -> 5f     // 21:30 - 00:30
                minsFromMidnight in 31..90 -> 4f       // 00:31 - 01:30
                minsFromMidnight in 91..165 -> 3f      // 01:31 - 02:45
                minsFromMidnight in -240..-151 -> 3.5f // 20:00 - 21:29
                else -> 2f
            }
        } else {
            3f
        }

        return (durScore + stageScore + efficiencyScore + latencyPts + consistencyPts)
            .toInt()
            .coerceIn(0, 100)
    }

    companion object {
        fun tierLabel(score: Int): String = when {
            score >= 90 -> "Excellent"
            score >= 80 -> "Good"
            score >= 60 -> "Fair"
            else -> "Needs Attention"
        }
    }
}

@Immutable
data class Spo2Data(
    val percent: Float,
    val timeMs: Long,
    val avgPercent: Float? = null,
    val source: SourceTag
)

@Immutable
data class CaloriesData(val totalKcal: Float?, val activeKcal: Float?, val source: SourceTag)

@Immutable
data class WeightPoint(val timeMs: Long, val kg: Float) {
    fun lbs(): Float = kg * 2.20462f
}

@Immutable
data class WeightData(
    val kg: Float,
    val timeMs: Long,
    val source: SourceTag,
    val series: List<WeightPoint> = emptyList()
) {
    fun lbs(): Float = kg * 2.20462f

    fun latestDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate()

    fun delta30dLbs(): Float? {
        val s = series.orEmpty()
        if (s.size < 2) return null
        val sorted = s.sortedBy { it.timeMs }
        return (sorted.last().kg - sorted.first().kg) * 2.20462f
    }

    fun max30dLbs(): Float {
        val s = series.orEmpty()
        return if (s.isNotEmpty()) s.maxOf { it.kg * 2.20462f } else lbs()
    }

    fun min30dLbs(): Float {
        val s = series.orEmpty()
        return if (s.isNotEmpty()) s.minOf { it.kg * 2.20462f } else lbs()
    }
}

@Immutable
data class VitalsSnapshot(
    val fetchedAtMs: Long,
    val glucose: GlucoseData?,
    val heart: HeartRateData?,
    val steps: StepsData?,
    val sleep: SleepData?,
    val spo2: Spo2Data?,
    val calories: CaloriesData?,
    val weight: WeightData?,
    val notes: List<String>
)
