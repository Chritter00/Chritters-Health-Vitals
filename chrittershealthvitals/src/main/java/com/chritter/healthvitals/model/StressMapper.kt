package com.chritter.healthvitals.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Immutable
data class TimestampedStressPoint(
    val timestampMs: Long,
    val rmssdMs: Int,
    val stressScore: Int,
    val isOnWrist: Boolean = true,
    val isCharging: Boolean = false
)

data class StressBaselinePoint(
    val timestampMs: Long,
    val hr: Double,
    val rmssdMs: Double,
    val lnRmssd: Double = if (rmssdMs > 0) ln(rmssdMs) else 0.0,
    val isAwakeResting: Boolean = true
)

data class BaselineStats(
    val meanLnRmssd: Double = DEFAULT_MEAN_LN_RMSSD,
    val stdLnRmssd: Double = DEFAULT_STD_LN_RMSSD,
    val meanHr: Double = DEFAULT_MEAN_HR,
    val stdHr: Double = DEFAULT_STD_HR
) {
    val effectiveStdLnRmssd: Double
        get() = maxOf(stdLnRmssd, MIN_STD_LN_RMSSD_FLOOR)

    val effectiveStdHr: Double
        get() = maxOf(stdHr, MIN_STD_HR_FLOOR)

    companion object {
        const val DEFAULT_MEAN_LN_RMSSD = 3.7
        const val DEFAULT_STD_LN_RMSSD = 0.4
        const val DEFAULT_MEAN_HR = 68.0
        const val DEFAULT_STD_HR = 8.0
        const val MIN_STD_LN_RMSSD_FLOOR = 0.15
        const val MIN_STD_HR_FLOOR = 2.0
    }
}

enum class StressTier(
    val label: String,
    val color: Color,
    val rangeMin: Int,
    val rangeMax: Int
) {
    HIGH("High", Color(0xFFFF6D24), 76, 100),
    MODERATE("Moderate", Color(0xFFFCC01E), 56, 75),
    LOW("Low", Color(0xFF52D11D), 26, 55),
    RELAXED("Relaxed", Color(0xFF1E88E5), 0, 25)
}

data class ZScoreStressResult(
    val hr: Double,
    val rmssdMs: Double,
    val lnRmssd: Double,
    val zHrv: Double,
    val zHr: Double,
    val zStress: Double,
    val stressScore: Int
)

object StressMapper {

    /**
     * Step 1: Clean Raw IBI Stream (60-Second Rolling Window)
     * 1. Motion Gate: If accelerometer/step data indicates active movement or steps during the 60s window, discard window.
     * 2. Artifact Beat Filter: Drop any IBI outside 300ms..2000ms (30–200 bpm), and drop any beat that differs by > 20%
     *    from the rolling median of surrounding 5 beats.
     */
    fun cleanIbiStream(
        rawIbis: List<Int>,
        isMotionActive: Boolean = false
    ): List<Int> {
        if (isMotionActive || rawIbis.isEmpty()) return emptyList()

        // 1. Drop IBIs outside 300 ms .. 2000 ms
        val rangeFiltered = rawIbis.filter { it in 300..2000 }
        if (rangeFiltered.isEmpty()) return emptyList()

        val n = rangeFiltered.size
        val cleanIbis = ArrayList<Int>(n)
        val window = IntArray(5)

        for (i in 0 until n) {
            val startIdx = maxOf(0, i - 2)
            val endIdx = minOf(n - 1, i + 2)
            val winLen = endIdx - startIdx + 1
            for (j in 0 until winLen) {
                window[j] = rangeFiltered[startIdx + j]
            }
            // Insertion sort tiny 3..5 element window without allocating subList/List objects.
            for (j in 1 until winLen) {
                val key = window[j]
                var k = j - 1
                while (k >= 0 && window[k] > key) {
                    window[k + 1] = window[k]
                    k--
                }
                window[k + 1] = key
            }
            val median = window[winLen / 2].toDouble()

            val currentBeat = rangeFiltered[i].toDouble()
            if (median > 0.0) {
                val diffRatio = abs(currentBeat - median) / median
                if (diffRatio <= 0.20) {
                    cleanIbis.add(rangeFiltered[i])
                }
            }
        }
        return cleanIbis
    }

    /**
     * Step 2: Compute Core Window Metrics (requires clean IBIs N >= 10)
     * Returns Triple(HR, RMSSD_ms, ln(RMSSD)) or null if N < 10.
     */
    fun computeCoreMetrics(cleanIbis: List<Int>): Triple<Double, Double, Double>? {
        val n = cleanIbis.size
        if (n < 10) return null

        val sumIbi = cleanIbis.sumOf { it.toDouble() }
        val meanIbi = sumIbi / n
        if (meanIbi <= 0.0) return null

        val hr = 60000.0 / meanIbi

        var sumSqDiffs = 0.0
        for (i in 0 until n - 1) {
            val diff = (cleanIbis[i + 1] - cleanIbis[i]).toDouble()
            sumSqDiffs += diff * diff
        }

        val rmssd = sqrt(sumSqDiffs / (n - 1))
        if (rmssd <= 0.0) return null

        val lnRmssd = ln(rmssd)
        return Triple(hr, rmssd, lnRmssd)
    }

    /**
     * Step 3: Compute Rolling 14-Day Baseline Stats
     * - Personal HR baseline (mean HR & std HR) is seeded/computed immediately if clean resting HR history exists.
     * - HRV baseline (mean lnRMSSD & std lnRMSSD) remains on fallback defaults (3.7 / 0.4) until at least
     *   3 distinct calendar days of live watch IBI/RMSSD readings (rmssdMs > 0) accumulate in Room.
     */
    fun computeBaselineStats(history: List<StressBaselinePoint>): BaselineStats {
        val cleanAwakeHistory = history.filter { it.isAwakeResting }
        if (cleanAwakeHistory.isEmpty()) return BaselineStats()

        val hrHistory = cleanAwakeHistory.filter { it.hr > 0.0 }
        val hrvHistory = cleanAwakeHistory.filter { it.rmssdMs > 0.0 }

        // 1. HR Baseline calculation (uses real personal history immediately)
        val (meanHr, stdHr) = if (hrHistory.isNotEmpty()) {
            val count = hrHistory.size
            val mHr = hrHistory.sumOf { it.hr } / count
            val varHr = if (count > 1) {
                hrHistory.sumOf { (it.hr - mHr) * (it.hr - mHr) } / (count - 1)
            } else 0.0
            val sHr = maxOf(sqrt(varHr), BaselineStats.MIN_STD_HR_FLOOR)
            mHr to sHr
        } else {
            BaselineStats.DEFAULT_MEAN_HR to BaselineStats.DEFAULT_STD_HR
        }

        // 2. HRV Baseline calculation (requires at least 3 distinct calendar days of live watch RMSSD readings)
        val distinctHrvDaysCount = hrvHistory.map { point ->
            val cal = Calendar.getInstance().apply { timeInMillis = point.timestampMs }
            "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
        }.toSet().size

        val (meanLnRmssd, stdLnRmssd) = if (distinctHrvDaysCount >= 3 && hrvHistory.isNotEmpty()) {
            val count = hrvHistory.size
            val mLn = hrvHistory.sumOf { it.lnRmssd } / count
            val varLn = if (count > 1) {
                hrvHistory.sumOf { (it.lnRmssd - mLn) * (it.lnRmssd - mLn) } / (count - 1)
            } else 0.0
            val sLn = maxOf(sqrt(varLn), BaselineStats.MIN_STD_LN_RMSSD_FLOOR)
            mLn to sLn
        } else {
            BaselineStats.DEFAULT_MEAN_LN_RMSSD to BaselineStats.DEFAULT_STD_LN_RMSSD
        }

        return BaselineStats(
            meanLnRmssd = meanLnRmssd,
            stdLnRmssd = stdLnRmssd,
            meanHr = meanHr,
            stdHr = stdHr
        )
    }

    /**
     * Step 3 & 4: Z-Scores & 0–100 Stress Score Calculation
     * Z_HRV = (mu_lnRMSSD - lnRMSSD_current) / sigma_lnRMSSD
     * Z_HR = (HR_current - mu_HR) / sigma_HR
     * Z_stress = 0.6 * Z_HRV + 0.4 * Z_HR
     * Stress Score = clamp(50 + 20 * Z_stress, 0, 100)
     */
    fun calculateZScoreStress(
        hr: Double,
        rmssdMs: Double,
        baseline: BaselineStats
    ): ZScoreStressResult {
        val lnRmssd = if (rmssdMs > 0.0) ln(rmssdMs) else 0.0

        val zHrv = (baseline.meanLnRmssd - lnRmssd) / baseline.effectiveStdLnRmssd
        val zHr = (hr - baseline.meanHr) / baseline.effectiveStdHr

        val zStress = 0.6 * zHrv + 0.4 * zHr
        val rawScore = 50.0 + 20.0 * zStress
        val stressScore = rawScore.roundToInt().coerceIn(0, 100)

        return ZScoreStressResult(
            hr = hr,
            rmssdMs = rmssdMs,
            lnRmssd = lnRmssd,
            zHrv = zHrv,
            zHr = zHr,
            zStress = zStress,
            stressScore = stressScore
        )
    }

    /**
     * Step 4: Map to UI Tiers
     * 0–25 Relaxed, 26–55 Low, 56–75 Moderate, 76–100 High.
     */
    fun getStressTier(stressScore: Int): StressTier {
        return when {
            stressScore >= 76 -> StressTier.HIGH
            stressScore >= 56 -> StressTier.MODERATE
            stressScore >= 26 -> StressTier.LOW
            else -> StressTier.RELAXED
        }
    }

    /**
     * Fallback mapping for RMSSD alone (uses baseline defaults)
     */
    fun rmssdToStressScore(rmssdMs: Int, hrBpm: Int = 68): Int {
        if (rmssdMs <= 0) return 0
        val baseline = BaselineStats()
        return calculateZScoreStress(hrBpm.toDouble(), rmssdMs.toDouble(), baseline).stressScore
    }
}
