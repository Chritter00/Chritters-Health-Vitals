package com.chritter.healthvitals.data

import android.content.Context
import com.chritter.healthvitals.model.*
import com.chritter.healthvitals.work.HealthLogSyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Collections
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Single entry point for health data. Queries Samsung Health Data SDK and Health Connect in
 * parallel for non-glucose metrics, and reads Blood Glucose exclusively from [GdhGlucoseDatabase].
 */
class HealthDataRepository(context: Context) {

    private val app = context.applicationContext
    val samsung = SamsungHealthSource(app)
    val healthConnect = HealthConnectSource(app)
    private val gdhDatabase = GdhGlucoseDatabase.getInstance(app)

    /**
     * @param previous last good snapshot; any metric that comes back empty/failed keeps its previous
     * value (so widgets never blank out). Day-scoped metrics are only carried within the same day.
     */
    suspend fun fetchSnapshot(
        previous: VitalsSnapshot? = null,
        zone: ZoneId = ZoneId.systemDefault()
    ): VitalsSnapshot = coroutineScope {
        val now = Instant.now()
        val todayDate = LocalDate.now(zone)
        val dayStart = todayDate.atStartOfDay(zone).toInstant()
        val dayAgo = now.minus(24, ChronoUnit.HOURS)
        val thirtyDaysAgo = now.minus(30, ChronoUnit.DAYS)
        val startOfSevenDaysAgo = todayDate.minusDays(6).atStartOfDay()
        val nowLocalDateTime = LocalDateTime.now(zone)
        val notes: MutableList<String> = Collections.synchronizedList(mutableListOf())

        suspend fun <T> guarded(src: HealthSource, label: String, block: suspend () -> T?): T? = try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            notes += "${src.kind.label} / $label: ${ErrorDescriber.describe(t)}"
            null
        }

        fun <T> both(label: String, read: suspend HealthSource.() -> T?): Pair<Deferred<T?>, Deferred<T?>> =
            async { guarded(samsung, label) { samsung.read() } } to
                async { guarded(healthConnect, label) { healthConnect.read() } }

        val h = both("heart rate") { heartSamples(now.minus(7, ChronoUnit.DAYS), now) }
        val st = both("steps") { steps(dayStart, now) }
        val sl = both("sleep") { sleep(now) }
        val ox = both("SpO2") { oxygen(dayAgo, now) }
        val ca = both("calories") { calories(dayStart, now) }
        val wt = both("weight") { weight(thirtyDaysAgo, now) }

        val hcWeeklyMapDeferred = async {
            guarded(healthConnect, "weekly steps") {
                healthConnect.dailyStepsGroupedByPeriod(startOfSevenDaysAgo, nowLocalDateTime)
            }
        }

        val gdhSeries = gdhDatabase.loadAllAsync()
        val defaultTag = SourceTag(SourceKind.GLUCO_DATA_HANDLER, "de.michelinside.glucodatahandler")
        val unifiedGlucoseData = GlucoseData(gdhSeries, defaultTag)

        val fresh = VitalsSnapshot(
            fetchedAtMs = now.toEpochMilli(),
            glucose = unifiedGlucoseData,
            heart = mergeHeart(h.first.await(), h.second.await(), zone),
            steps = mergeSteps(st.first.await(), st.second.await(), hcWeeklyMapDeferred.await()),
            sleep = mergeSleep(sl.first.await(), sl.second.await()),
            spo2 = mergeSpo2(ox.first.await(), ox.second.await()),
            calories = mergeCalories(ca.first.await(), ca.second.await()),
            weight = mergeWeight(wt.first.await(), wt.second.await()),
            notes = notes.toList()
        )

        try {
            HealthLogSyncManager.getInstance(app).enqueueSnapshotMetrics(fresh)
            HealthLogSyncScheduler.triggerImmediateSync(app)
        } catch (e: Throwable) {
            // Guard background sync from disrupting repository snapshot fetch
        }

        carryOver(fresh, previous, zone)
    }

    private fun carryOver(fresh: VitalsSnapshot, old: VitalsSnapshot?, zone: ZoneId): VitalsSnapshot {
        if (old == null) return fresh
        val sameDay = Instant.ofEpochMilli(old.fetchedAtMs).atZone(zone).toLocalDate() ==
            Instant.ofEpochMilli(fresh.fetchedAtMs).atZone(zone).toLocalDate()

        return fresh.copy(
            glucose = fresh.glucose ?: old.glucose,
            heart = fresh.heart ?: old.heart.takeIf { sameDay },
            steps = fresh.steps ?: old.steps.takeIf { sameDay },
            sleep = fresh.sleep ?: old.sleep,
            spo2 = fresh.spo2 ?: old.spo2,
            calories = fresh.calories ?: old.calories.takeIf { sameDay },
            weight = fresh.weight ?: old.weight
        )
    }

    // ---- Non-Glucose Source Mergers --------------------------------------------------------

    private fun filterAndSmoothHrSamples(samples: List<HrSample>): List<HrSample> {
        if (samples.isEmpty()) return emptyList()

        val result = ArrayList<HrSample>()
        var lastAcceptedBpm = 0
        var pendingSpikeCount = 0
        var pendingSpikeBpm = 0

        val window = ArrayDeque<Int>()
        var ema = 0.0

        for (sample in samples) {
            if (sample.bpm !in 31..219) continue

            val isAccepted = if (lastAcceptedBpm == 0) {
                lastAcceptedBpm = sample.bpm
                pendingSpikeCount = 0
                true
            } else {
                val diff = abs(sample.bpm - lastAcceptedBpm)
                if (diff <= 25) {
                    lastAcceptedBpm = sample.bpm
                    pendingSpikeCount = 0
                    true
                } else {
                    if (pendingSpikeCount > 0 && abs(sample.bpm - pendingSpikeBpm) <= 15) {
                        pendingSpikeCount++
                        if (pendingSpikeCount >= 3) {
                            lastAcceptedBpm = sample.bpm
                            pendingSpikeCount = 0
                            true
                        } else {
                            false
                        }
                    } else {
                        pendingSpikeCount = 1
                        pendingSpikeBpm = sample.bpm
                        false
                    }
                }
            }

            if (isAccepted) {
                if (window.size >= 5) window.removeFirst()
                window.addLast(sample.bpm)
                val sorted = window.sorted()
                val median = sorted[sorted.size / 2]

                if (ema == 0.0) {
                    ema = median.toDouble()
                } else {
                    ema = 0.35 * median + 0.65 * ema
                }

                val smoothedBpm = ema.roundToInt()
                result.add(
                    sample.copy(
                        bpm = smoothedBpm,
                        min = minOf(sample.min, smoothedBpm),
                        max = maxOf(sample.max, smoothedBpm)
                    )
                )
            }
        }
        return result
    }

    private fun mergeHeart(sam: HrRaw?, hc: HrRaw?, zone: ZoneId): HeartRateData? {
        val s = sam?.takeIf { it.samples.isNotEmpty() }
        val h = hc?.takeIf { it.samples.isNotEmpty() }
        if (s == null && h == null) return null

        val seen = HashSet<Long>()
        val rawAll = ArrayList<HrSample>()
        listOfNotNull(s, h).forEach { raw ->
            raw.samples.filter { it.bpm in 31..219 }.forEach { if (seen.add(it.timeMs / 30_000L)) rawAll += it }
        }
        if (rawAll.isEmpty()) return null
        rawAll.sortBy { it.timeMs }

        val all = filterAndSmoothHrSamples(rawAll)
        if (all.isEmpty()) return null
        val latest = all.last()

        val samsungNewest = s != null && (h == null || s.samples.maxOf { it.timeMs } >= h.samples.maxOf { it.timeMs })
        val tag = (if (samsungNewest) s else h)!!.source

        val todayDate = LocalDate.now(zone)
        val todaySamples = all.filter { Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate() == todayDate }
        val displaySamples = if (todaySamples.isNotEmpty()) todaySamples else all.filter { it.timeMs >= latest.timeMs - 24 * 3600 * 1000L }

        val bars = displaySamples
            .groupBy { Instant.ofEpochMilli(it.timeMs).atZone(zone).hour / 2 }
            .map { (slot, l) -> HrBar(slot, l.minOf { it.min }, l.maxOf { it.max }) }
            .sortedBy { it.slot }

        val dayNames = listOf("M", "T", "W", "T", "F", "S", "S")
        val weeklyResting = (6 downTo 0).map { daysBack ->
            val date = todayDate.minusDays(daysBack.toLong())
            val daySamples = all.filter { Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate() == date }
            val minBpm = if (daySamples.isNotEmpty()) daySamples.minOf { it.min } else null
            val dayLabel = dayNames[(date.dayOfWeek.value - 1) % 7]
            HrDailyTrend(dayLabel, minBpm)
        }

        return HeartRateData(
            latestBpm = latest.bpm,
            latestTimeMs = latest.timeMs,
            avgBpm = displaySamples.map { it.bpm }.average().roundToInt(),
            sampleCount = displaySamples.size,
            bars = bars,
            source = tag,
            restingBpm = todaySamples.minOfOrNull { it.min } ?: latest.bpm,
            dailyMinBpm = todaySamples.minOfOrNull { it.min } ?: latest.bpm,
            dailyMaxBpm = todaySamples.maxOfOrNull { it.max } ?: latest.bpm,
            weeklyResting = weeklyResting
        )
    }

    private fun mergeSteps(
        sam: StepsRaw?,
        hc: StepsRaw?,
        hcWeeklyMap: Map<LocalDate, Long>?
    ): StepsData? {
        if (sam == null && hc == null && hcWeeklyMap.isNullOrEmpty()) return null
        val winner = when {
            sam == null -> hc ?: StepsRaw(0L, SourceTag(SourceKind.HEALTH_CONNECT, null))
            hc == null -> sam
            hc.total > sam.total -> hc
            else -> sam
        }
        val goal = AppPrefs(app).stepGoal.toLong()
        val zone = ZoneId.systemDefault()
        val todayDate = LocalDate.now(zone)
        val dayNames = listOf("M", "T", "W", "T", "F", "S", "S")

        val weeklyMap = hcWeeklyMap.orEmpty()

        val dailyTotalsMap = (6 downTo 0).associate { daysBack ->
            val date = todayDate.minusDays(daysBack.toLong())
            val healthConnectTodaySteps = weeklyMap[date] ?: 0L
            val liveStepsToday = winner.total
            val dayTotal = if (daysBack == 0) maxOf(healthConnectTodaySteps, liveStepsToday) else healthConnectTodaySteps
            date to dayTotal
        }

        val weeklySteps = (6 downTo 0).map { daysBack ->
            val date = todayDate.minusDays(daysBack.toLong())
            val dayLabel = dayNames[(date.dayOfWeek.value - 1) % 7]
            val dayTotal = dailyTotalsMap[date] ?: 0L
            DayStepCount(dayLabel, dayTotal, dayTotal >= goal)
        }

        var streakDays = 0
        val todaySteps = dailyTotalsMap[todayDate] ?: 0L
        val todayMet = todaySteps >= goal

        var checkDate = if (todayMet) todayDate else todayDate.minusDays(1)
        while (true) {
            val steps = dailyTotalsMap[checkDate] ?: 0L
            if (steps >= goal) {
                streakDays++
                checkDate = checkDate.minusDays(1)
            } else {
                break
            }
        }

        val effectiveTotal = maxOf(winner.total, dailyTotalsMap[todayDate] ?: 0L)

        return StepsData(
            total = effectiveTotal,
            samsungTotal = sam?.total,
            healthConnectTotal = hc?.total,
            source = winner.source,
            weeklySteps = weeklySteps,
            streakDays = streakDays
        )
    }

    private fun mergeSleep(sam: SleepData?, hc: SleepData?): SleepData? {
        if (sam == null) return hc
        if (hc == null) return sam
        val diff = sam.endMs - hc.endMs
        val winner = when {
            abs(diff) <= 30 * 60_000L -> if (sam.hasStages || !hc.hasStages) sam else hc
            diff > 0 -> sam
            else -> hc
        }
        return winner.copy(
            sleepingHr = winner.sleepingHr ?: sam.sleepingHr ?: hc.sleepingHr,
            minSpo2 = winner.minSpo2 ?: sam.minSpo2 ?: hc.minSpo2
        )
    }

    private fun mergeSpo2(sam: Spo2Data?, hc: Spo2Data?): Spo2Data? {
        if (sam == null) return hc
        if (hc == null) return sam
        return if (sam.timeMs >= hc.timeMs) sam else hc
    }

    private fun mergeCalories(sam: CaloriesData?, hc: CaloriesData?): CaloriesData? {
        if (sam == null) return hc
        if (hc == null) return sam
        val total = listOfNotNull(sam.totalKcal, hc.totalKcal).maxOrNull()
        val active = listOfNotNull(sam.activeKcal, hc.activeKcal).maxOrNull()
        val samWins = (sam.totalKcal ?: 0f) >= (hc.totalKcal ?: 0f)
        return CaloriesData(total, active, if (samWins) sam.source else hc.source)
    }

    /**
     * Queries the most recent Health Connect weight timestamp without a 30-day lookback cap.
     * Returns [Result.success] with `null` when Health Connect is readable and has no weight
     * records, or [Result.failure] when Health Connect is unavailable, unpermitted, or fails.
     */
    suspend fun latestHealthConnectWeightTimeMs(): Result<Long?> {
        return try {
            if (!healthConnect.hasWeightReadPermission()) {
                Result.failure(IllegalStateException("Health Connect weight read permission not granted or unavailable"))
            } else {
                Result.success(healthConnect.latestWeightTimestampMs())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun mergeWeight(sam: WeightData?, hc: WeightData?): WeightData? {
        if (sam == null) return hc
        if (hc == null) return sam
        val winner = if (sam.timeMs >= hc.timeMs) sam else hc
        val combinedSeries = (sam.series + hc.series)
            .distinctBy { it.timeMs / (60 * 1000L) }
            .sortedBy { it.timeMs }
        return winner.copy(series = if (combinedSeries.isNotEmpty()) combinedSeries else winner.series)
    }
}
