package com.chritter.healthvitals.chart

import com.chritter.healthvitals.model.TimestampedStressPoint
import com.chritter.healthvitals.model.TimestampedTempPoint

enum class VitalsGapReason {
    OFF_WRIST,
    CHARGING,
    NO_DATA
}

data class VitalsChartGap(
    val startMs: Long,
    val endMs: Long,
    val reason: VitalsGapReason
)

data class DeviceStatusInterval(
    val id: Long = 0L,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
    val reason: VitalsGapReason
)

private data class RawGapCheckPoint(
    val timestampMs: Long,
    val isOnWrist: Boolean,
    val isCharging: Boolean
)

private const val MERGE_TOLERANCE_MS = 30_000L
private const val MIN_SINGLE_POINT_GAP_MS = 60_000L

/**
 * Computes a unified, non-overlapping list of gap intervals (Off-Wrist vs Charging)
 * shared across Vitals charts (Stress & Skin Temp Live).
 *
 * - Explicit Room [statusIntervals] and inactive telemetry flags (`!isOnWrist` / `isCharging`)
 *   always produce gap bands at their exact spans.
 * - Brief on-wrist sensor dropouts (< [silentBlackoutMs]) with no off-wrist/charging evidence
 *   are intentionally NOT flagged as gaps so charts can bridge sparse readings cleanly.
 * - True long telemetry blackouts (>= [silentBlackoutMs]) produce `NO_DATA` bands
 *   only across spans not already covered by explicit intervals.
 * - `CHARGING` takes priority over `OFF_WRIST`, and both take priority over `NO_DATA`.
 */
fun calculateUnifiedChartGaps(
    stressPoints: List<TimestampedStressPoint>,
    tempPoints: List<TimestampedTempPoint>,
    isWatchOnWrist: Boolean,
    isCharging: Boolean,
    windowStartMs: Long,
    windowEndMs: Long,
    gapLimitMs: Long = 15 * 60 * 1000L,
    statusIntervals: List<DeviceStatusInterval> = emptyList(),
    silentBlackoutMs: Long = maxOf(gapLimitMs * 3L, 60 * 60 * 1000L)
): List<VitalsChartGap> {
    if (windowEndMs <= windowStartMs) return emptyList()

    val explicitStatusGaps = ArrayList<VitalsChartGap>(statusIntervals.size)
    val rawGaps = ArrayList<VitalsChartGap>()

    // 1. Persisted status intervals from Room with an explicit start inside the window (authoritative).
    //    Intervals whose startTimeMs precedes windowStartMs (e.g., an end event without a matching
    //    start inside the window) are NOT backfilled to windowStartMs.
    for (interval in statusIntervals) {
        val rawEnd = interval.endTimeMs ?: windowEndMs
        if (interval.startTimeMs <= 0L || interval.startTimeMs < windowStartMs || interval.startTimeMs >= windowEndMs) continue
        if (rawEnd <= windowStartMs) continue
        val start = interval.startTimeMs
        val end = rawEnd.coerceIn(windowStartMs, windowEndMs)
        if (end > start) {
            val gap = VitalsChartGap(start, end, interval.reason)
            explicitStatusGaps.add(gap)
            rawGaps.add(gap)
        }
    }

    // 2. Single-pass collection & sort of telemetry points in window
    val allPoints = ArrayList<RawGapCheckPoint>(stressPoints.size + tempPoints.size)
    for (pt in stressPoints) {
        if (pt.timestampMs in windowStartMs..windowEndMs) {
            allPoints.add(RawGapCheckPoint(pt.timestampMs, pt.isOnWrist, pt.isCharging))
        }
    }
    for (pt in tempPoints) {
        if (pt.timestampMs in windowStartMs..windowEndMs) {
            allPoints.add(RawGapCheckPoint(pt.timestampMs, pt.isOnWrist, pt.isCharging))
        }
    }
    allPoints.sortBy { it.timestampMs }

    val validPoints = ArrayList<RawGapCheckPoint>(allPoints.size)
    for (pt in allPoints) {
        if (pt.isOnWrist && !pt.isCharging) {
            validPoints.add(pt)
        }
    }

    // 3. Extract explicit inactive runs from telemetry flags in a single O(N) scan
    var i = 0
    while (i < allPoints.size) {
        val pt = allPoints[i]
        if (pt.isOnWrist && !pt.isCharging) {
            i++
            continue
        }
        val reason = if (pt.isCharging) VitalsGapReason.CHARGING else VitalsGapReason.OFF_WRIST
        var j = i
        while (j + 1 < allPoints.size) {
            val next = allPoints[j + 1]
            if (next.isOnWrist && !next.isCharging) break
            val nextReason = if (next.isCharging) VitalsGapReason.CHARGING else VitalsGapReason.OFF_WRIST
            if (nextReason != reason) break
            j++
        }

        val runStart = allPoints[i].timestampMs
        var runEnd = allPoints[j].timestampMs
        val nextPt = allPoints.getOrNull(j + 1)

        // Check if Room already persisted an explicit interval covering this telemetry run
        val coveredByRoom = explicitStatusGaps.any {
            it.startMs <= runEnd + MERGE_TOLERANCE_MS && it.endMs >= runStart - MERGE_TOLERANCE_MS
        }

        if (!coveredByRoom) {
            if (nextPt != null && nextPt.timestampMs > runEnd && (nextPt.timestampMs - runEnd) < silentBlackoutMs) {
                // Watch reported inactive and briefly went silent until nextPt
                runEnd = nextPt.timestampMs
            } else if (nextPt == null && (!isWatchOnWrist || isCharging) && (windowEndMs - runEnd) < silentBlackoutMs) {
                runEnd = windowEndMs
            } else if (runEnd == runStart) {
                runEnd = (runStart + MIN_SINGLE_POINT_GAP_MS).coerceAtMost(windowEndMs)
            }
            if (runEnd > runStart) {
                rawGaps.add(VitalsChartGap(runStart, runEnd, reason))
            }
        } else if (runEnd > runStart) {
            rawGaps.add(VitalsChartGap(runStart, runEnd, reason))
        }

        i = j + 1
    }

    // Snapshot merged explicit coverage so inferred blackouts never add false wings around Room intervals
    val explicitCoverage = mergeAnyIntervals(rawGaps)

    // 4. Handle long unexplained telemetry blackouts (>= silentBlackoutMs) & live trailing state
    val isCurrentlyInactive = !isWatchOnWrist || isCharging
    val liveReason = if (
        isCharging || statusIntervals.any {
            it.endTimeMs == null &&
                it.reason == VitalsGapReason.CHARGING &&
                it.startTimeMs >= windowStartMs &&
                it.startTimeMs < windowEndMs
        }
    ) {
        VitalsGapReason.CHARGING
    } else {
        VitalsGapReason.OFF_WRIST
    }

    if (validPoints.isEmpty()) {
        if (isCurrentlyInactive) {
            val hasLiveTail = rawGaps.any {
                it.endMs >= windowEndMs - MIN_SINGLE_POINT_GAP_MS && it.reason == liveReason
            }
            if (!hasLiveTail) {
                val anchorStart = explicitCoverage.lastOrNull()?.endMs
                    ?: if (liveReason == VitalsGapReason.CHARGING) null else windowStartMs
                if (anchorStart != null && windowEndMs > anchorStart) {
                    rawGaps.add(VitalsChartGap(anchorStart, windowEndMs, liveReason))
                }
            }
        }
    } else {
        // Intermediate unexplained blackouts between consecutive valid readings
        for (idx in 0 until validPoints.size - 1) {
            val p1Ms = validPoints[idx].timestampMs
            val p2Ms = validPoints[idx + 1].timestampMs
            if (p2Ms - p1Ms >= silentBlackoutMs) {
                val uncoveredSpans = subtractIntervals(
                    base = listOf(VitalsChartGap(p1Ms, p2Ms, VitalsGapReason.NO_DATA)),
                    subtractors = explicitCoverage
                )
                for (span in uncoveredSpans) {
                    if (span.endMs - span.startMs >= silentBlackoutMs) {
                        rawGaps.add(span)
                    }
                }
            }
        }

        // Trailing gap up to windowEndMs (now)
        val lastValidMs = validPoints.last().timestampMs
        if (isCurrentlyInactive) {
            val hasLiveTail = rawGaps.any {
                it.endMs >= windowEndMs - MIN_SINGLE_POINT_GAP_MS && it.reason == liveReason
            }
            if (!hasLiveTail) {
                // Preserve any earlier distinct gap (e.g., OFF_WRIST before CHARGING)
                val lastGapEndAfterValid = explicitCoverage
                    .lastOrNull { it.endMs >= lastValidMs && it.endMs < windowEndMs }
                    ?.endMs
                val anchorStart = maxOf(lastValidMs, lastGapEndAfterValid ?: lastValidMs)
                if (windowEndMs > anchorStart) {
                    rawGaps.add(VitalsChartGap(anchorStart, windowEndMs, liveReason))
                }
            }
        } else if (windowEndMs - lastValidMs >= silentBlackoutMs) {
            val uncoveredTail = subtractIntervals(
                base = listOf(VitalsChartGap(lastValidMs, windowEndMs, VitalsGapReason.NO_DATA)),
                subtractors = explicitCoverage
            )
            for (span in uncoveredTail) {
                if (span.endMs - span.startMs >= silentBlackoutMs) {
                    rawGaps.add(span)
                }
            }
        }
    }

    // 5. Priority resolution: merge by reason, subtract CHARGING from OFF_WRIST, and both from NO_DATA
    val chargingMerged = mergeSameReasonGaps(
        rawGaps.filter { it.reason == VitalsGapReason.CHARGING }
    )
    val offWristMerged = mergeSameReasonGaps(
        rawGaps.filter { it.reason == VitalsGapReason.OFF_WRIST }
    )
    val resolvedOffWrist = subtractIntervals(
        base = offWristMerged,
        subtractors = chargingMerged
    )
    val explicitMerged = mergeAnyIntervals(chargingMerged + resolvedOffWrist)
    val noDataMerged = mergeSameReasonGaps(
        rawGaps.filter { it.reason == VitalsGapReason.NO_DATA }
    )
    val resolvedNoData = subtractIntervals(
        base = noDataMerged,
        subtractors = explicitMerged
    )

    val finalGaps = ArrayList<VitalsChartGap>(chargingMerged.size + resolvedOffWrist.size + resolvedNoData.size)
    finalGaps.addAll(chargingMerged)
    finalGaps.addAll(resolvedOffWrist)
    finalGaps.addAll(resolvedNoData)
    finalGaps.sortBy { it.startMs }
    return finalGaps
}

private fun mergeSameReasonGaps(gaps: List<VitalsChartGap>): List<VitalsChartGap> {
    if (gaps.isEmpty()) return emptyList()
    val sorted = gaps.sortedBy { it.startMs }
    val merged = ArrayList<VitalsChartGap>(sorted.size)
    merged.add(sorted[0])
    for (i in 1 until sorted.size) {
        val curr = sorted[i]
        val prev = merged[merged.lastIndex]
        if (curr.startMs <= prev.endMs + MERGE_TOLERANCE_MS) {
            merged[merged.lastIndex] = prev.copy(endMs = maxOf(prev.endMs, curr.endMs))
        } else {
            merged.add(curr)
        }
    }
    return merged
}

private fun mergeAnyIntervals(gaps: List<VitalsChartGap>): List<VitalsChartGap> {
    if (gaps.isEmpty()) return emptyList()
    val sorted = gaps.sortedBy { it.startMs }
    val merged = ArrayList<VitalsChartGap>(sorted.size)
    merged.add(sorted[0])
    for (i in 1 until sorted.size) {
        val curr = sorted[i]
        val prev = merged[merged.lastIndex]
        if (curr.startMs <= prev.endMs + MERGE_TOLERANCE_MS) {
            merged[merged.lastIndex] = prev.copy(endMs = maxOf(prev.endMs, curr.endMs))
        } else {
            merged.add(curr)
        }
    }
    return merged
}

/**
 * Subtracts sorted, non-overlapping [subtractors] from sorted [base] intervals,
 * preserving both leading and trailing pieces when a subtractor sits inside a base span.
 */
private fun subtractIntervals(
    base: List<VitalsChartGap>,
    subtractors: List<VitalsChartGap>
): List<VitalsChartGap> {
    if (base.isEmpty() || subtractors.isEmpty()) return base
    val result = ArrayList<VitalsChartGap>(base.size)
    for (b in base) {
        var curStart = b.startMs
        val curEnd = b.endMs
        for (sub in subtractors) {
            if (sub.endMs <= curStart) continue
            if (sub.startMs >= curEnd) break
            if (sub.startMs > curStart) {
                result.add(b.copy(startMs = curStart, endMs = sub.startMs))
            }
            curStart = maxOf(curStart, sub.endMs)
            if (curStart >= curEnd) break
        }
        if (curStart < curEnd) {
            result.add(b.copy(startMs = curStart, endMs = curEnd))
        }
    }
    return result
}