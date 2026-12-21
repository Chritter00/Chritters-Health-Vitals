package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import com.chritter.healthvitals.model.BaselineStats
import com.chritter.healthvitals.model.StressMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/**
 * Manager to perform a one-time 14-day historical baseline backfill from Health Connect (HealthConnectClient).
 *
 * Queries HeartRateRecord and RestingHeartRateRecord for the past 14 days (TimeRangeFilter.between(now - 14 days, now)),
 * filtering out samples recorded during active workouts (ExerciseSessionRecord) or high-step intervals so only quiet
 * resting heart rates are used.
 *
 * Seeds the personal HR baseline mean (mu_HR) and standard deviation (sigma_HR) in Room immediately from those Health Connect
 * records so the 40% HR Z-score weight uses real personal history on Day 1.
 *
 * Keeps the HRV baseline (mu_lnRMSSD = 3.7, sigma_lnRMSSD = 0.4) on fallback defaults until at least 3 days of live watch
 * IBI/RMSSD readings accumulate in Room, then transitions automatically to the live rolling 14-day HRV baseline.
 */
object HealthConnectBaselineBackfillManager {

    private const val TAG = "HcBaselineBackfill"

    suspend fun perform14DayHcBaselineBackfill(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val prefs = AppPrefs(appCtx)

        if (!force && prefs.isHcHrBaselineBackfilled) {
            Log.d(TAG, "14-day Health Connect HR baseline backfill already completed. Skipping.")
            return@withContext false
        }

        val hcSource = HealthConnectSource(appCtx)
        val status = hcSource.status()
        if (status.state != HcState.OK) {
            Log.d(TAG, "Health Connect is not in OK status (${status.detail}). Skipping backfill for now.")
            return@withContext false
        }

        val now = Instant.now()
        val fourteenDaysAgo = now.minus(14, ChronoUnit.DAYS)

        Log.d(TAG, "Querying Health Connect for past 14 days resting heart rate records...")
        val samples = try {
            hcSource.fetchHistoricalRestingHeartRates(fourteenDaysAgo, now)
        } catch (t: Throwable) {
            Log.e(TAG, "Error querying Health Connect HR records for backfill", t)
            return@withContext false
        }

        if (samples.isEmpty()) {
            Log.d(TAG, "No historical HR records returned from Health Connect for backfill.")
            return@withContext false
        }

        Log.d(TAG, "Retrieved ${samples.size} quiet resting HR samples from Health Connect.")

        // 1. Seed/Calculate personal HR baseline mean (mu_HR) and std dev (sigma_HR)
        val hrValues = samples.map { it.second.toDouble() }
        val meanHr = hrValues.average()
        val varHr = if (hrValues.size > 1) {
            hrValues.sumOf { (it - meanHr) * (it - meanHr) } / (hrValues.size - 1)
        } else 0.0
        val stdHr = maxOf(sqrt(varHr), BaselineStats.MIN_STD_HR_FLOOR)

        // HRV baseline stays on fallback defaults (3.7 / 0.4) until 3 days of live watch RMSSD readings exist in Room
        val initialBaseline = BaselineStats(
            meanLnRmssd = BaselineStats.DEFAULT_MEAN_LN_RMSSD,
            stdLnRmssd = BaselineStats.DEFAULT_STD_LN_RMSSD,
            meanHr = meanHr,
            stdHr = stdHr
        )

        Log.d(TAG, "Seeding personal HR baseline: meanHr=%.2f, stdHr=%.2f from ${samples.size} HC records.".format(meanHr, stdHr))

        val db = GdhGlucoseDatabase.getInstance(appCtx)
        val stressDao = db.stressReadingDao()

        val existingReadingsMap = stressDao.loadAll().associateBy { it.timestampMs }

        val entitiesToInsert = mutableListOf<StressReadingEntity>()
        for ((timeMs, bpm) in samples) {
            val existing = existingReadingsMap[timeMs]
            if (existing != null && existing.rmssdMs > 0) {
                // Preserve live watch reading if it already exists at this timestamp
                continue
            }
            val zResult = StressMapper.calculateZScoreStress(bpm.toDouble(), 0.0, initialBaseline)
            entitiesToInsert.add(
                StressReadingEntity(
                    timestampMs = timeMs,
                    hr = bpm.toDouble(),
                    rmssdMs = 0,
                    lnRmssd = 0.0,
                    zHrv = zResult.zHrv,
                    zHr = zResult.zHr,
                    zStress = zResult.zStress,
                    stressScore = zResult.stressScore,
                    isOnWrist = true,
                    isCharging = false,
                    isAwakeResting = true
                )
            )
        }

        if (entitiesToInsert.isNotEmpty()) {
            stressDao.insertOrUpdateAll(entitiesToInsert)
            Log.d(TAG, "Successfully seeded ${entitiesToInsert.size} Health Connect HR baseline entities into Room.")
        }

        prefs.isHcHrBaselineBackfilled = true
        true
    }
}
