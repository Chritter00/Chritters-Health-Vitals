package com.chritter.healthvitals.data

import com.chritter.healthvitals.model.SleepData
import com.chritter.healthvitals.model.SourceTag
import java.util.TreeSet
import kotlin.math.roundToLong

/**
 * Resolves raw sleep session records/points into a single consistent [SleepData] episode:
 * - Groups contiguous or overlapping sessions within a 120-minute gap into one night's episode.
 * - Sweeps overlapping stage intervals without double-counting.
 * - Accumulates stage durations in milliseconds before rounding to minutes, avoiding per-segment
 *   integer truncation loss.
 * - Computes initial sleep latency and reconciles awake time against the session window.
 */
object SleepSessionResolver {

    enum class StageKind(val specificity: Int) {
        AWAKE(2),
        LIGHT(2),
        DEEP(2),
        REM(2),
        SLEEPING(1)
    }

    data class RawStage(
        val startMs: Long,
        val endMs: Long,
        val kind: StageKind
    )

    data class RawSession(
        val startMs: Long,
        val endMs: Long,
        val reportedAsleepMin: Long? = null,
        val stages: List<RawStage> = emptyList(),
        val originPackage: String? = null
    )

    private const val MAX_EPISODE_GAP_MS = 120 * 60_000L

    fun resolveLatestEpisode(
        sessions: List<RawSession>,
        defaultSource: SourceTag,
        sleepingHr: Int? = null,
        minSpo2: Float? = null
    ): SleepData? {
        val valid = sessions.filter { it.endMs > it.startMs }
        if (valid.isEmpty()) return null

        val sortedDesc = valid.sortedByDescending { it.endMs }
        val anchor = sortedDesc.first()
        val preferredOrigin = anchor.originPackage

        val episodeSessions = mutableListOf(anchor)
        var episodeStart = anchor.startMs
        var episodeEnd = anchor.endMs

        for (i in 1 until sortedDesc.size) {
            val candidate = sortedDesc[i]
            // Avoid mixing records from a different tracker when the primary source already has stages.
            if (preferredOrigin != null &&
                candidate.originPackage != null &&
                candidate.originPackage != preferredOrigin &&
                anchor.stages.isNotEmpty()
            ) {
                continue
            }

            val overlaps = candidate.endMs >= episodeStart && candidate.startMs <= episodeEnd
            val gapBeforeEpisode = episodeStart - candidate.endMs
            if (overlaps || gapBeforeEpisode in 0..MAX_EPISODE_GAP_MS) {
                episodeSessions += candidate
                if (candidate.startMs < episodeStart) episodeStart = candidate.startMs
                if (candidate.endMs > episodeEnd) episodeEnd = candidate.endMs
            } else if (candidate.endMs < episodeStart - MAX_EPISODE_GAP_MS) {
                break
            }
        }

        val allStages = episodeSessions
            .sortedBy { it.startMs }
            .flatMap { it.stages }
            .filter { it.endMs > it.startMs }

        var awakeMs = 0L
        var lightMs = 0L
        var deepMs = 0L
        var remMs = 0L
        var genericMs = 0L
        var firstAsleepMs: Long? = null

        if (allStages.isNotEmpty()) {
            val boundaries = TreeSet<Long>()
            for (s in allStages) {
                val cs = s.startMs.coerceIn(episodeStart, episodeEnd)
                val ce = s.endMs.coerceIn(episodeStart, episodeEnd)
                if (ce > cs) {
                    boundaries.add(cs)
                    boundaries.add(ce)
                }
            }
            val pts = boundaries.toList()
            for (i in 0 until pts.size - 1) {
                val t0 = pts[i]
                val t1 = pts[i + 1]
                val dt = t1 - t0
                if (dt <= 0L) continue

                var best: RawStage? = null
                for (s in allStages) {
                    if (s.startMs <= t0 && s.endMs >= t1) {
                        if (best == null || s.kind.specificity >= best.kind.specificity) {
                            best = s
                        }
                    }
                }
                when (best?.kind) {
                    StageKind.AWAKE -> awakeMs += dt
                    StageKind.LIGHT -> {
                        lightMs += dt
                        if (firstAsleepMs == null) firstAsleepMs = t0
                    }
                    StageKind.DEEP -> {
                        deepMs += dt
                        if (firstAsleepMs == null) firstAsleepMs = t0
                    }
                    StageKind.REM -> {
                        remMs += dt
                        if (firstAsleepMs == null) firstAsleepMs = t0
                    }
                    StageKind.SLEEPING -> {
                        genericMs += dt
                        if (firstAsleepMs == null) firstAsleepMs = t0
                    }
                    null -> Unit
                }
            }
        }

        val hasStages = (lightMs + deepMs + remMs) > 0L
        val totalAsleepMs = lightMs + deepMs + remMs + genericMs
        val targetAsleepMin = (totalAsleepMs / 60_000.0).roundToLong()

        val (deepMin, lightMin, remMin, genericMin) = allocateMinutes(
            targetTotalMin = targetAsleepMin,
            durationsMs = longArrayOf(deepMs, lightMs, remMs, genericMs)
        )
        val explicitAwakeMin = (awakeMs / 60_000.0).roundToLong()
        val windowMin = ((episodeEnd - episodeStart) / 60_000.0).roundToLong()

        val reportedTotalAsleep = episodeSessions
            .mapNotNull { it.reportedAsleepMin?.takeIf { m -> m > 0L } }
            .sum()

        val asleepMin = when {
            hasStages -> deepMin + lightMin + remMin + genericMin
            genericMin > 0L -> genericMin
            reportedTotalAsleep > 0L -> reportedTotalAsleep
            else -> windowMin
        }

        val awakeMin = maxOf(explicitAwakeMin, (windowMin - asleepMin).coerceAtLeast(0L))
        val latencyMin = if (firstAsleepMs != null && firstAsleepMs > episodeStart) {
            ((firstAsleepMs - episodeStart) / 60_000.0).roundToLong().coerceAtLeast(0L)
        } else {
            0L
        }

        val resolvedSource = preferredOrigin?.let { defaultSource.copy(origin = it) } ?: defaultSource

        return SleepData(
            startMs = episodeStart,
            endMs = episodeEnd,
            asleepMin = asleepMin,
            awakeMin = awakeMin,
            lightMin = lightMin,
            deepMin = deepMin,
            remMin = remMin,
            hasStages = hasStages,
            source = resolvedSource,
            sleepingHr = sleepingHr,
            minSpo2 = minSpo2,
            latencyMin = latencyMin
        )
    }

    private fun allocateMinutes(targetTotalMin: Long, durationsMs: LongArray): LongArray {
        val out = LongArray(durationsMs.size)
        if (targetTotalMin <= 0L) return out

        val remainders = LongArray(durationsMs.size)
        var floorSum = 0L
        for (i in durationsMs.indices) {
            val ms = durationsMs[i].coerceAtLeast(0L)
            val mins = ms / 60_000L
            out[i] = mins
            remainders[i] = ms % 60_000L
            floorSum += mins
        }

        var delta = (targetTotalMin - floorSum).toInt()
        if (delta > 0) {
            val order = durationsMs.indices.sortedByDescending { remainders[it] }
            for (idx in order) {
                if (delta <= 0) break
                if (durationsMs[idx] > 0L) {
                    out[idx] += 1L
                    delta--
                }
            }
        }
        return out
    }
}
