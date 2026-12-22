package com.chritter.healthvitals.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chritter.healthvitals.chart.DeviceStatusInterval
import com.chritter.healthvitals.chart.VitalsGapReason
import com.chritter.healthvitals.chart.calculateUnifiedChartGaps
import com.chritter.healthvitals.model.StressMapper
import com.chritter.healthvitals.model.StressTier
import com.chritter.healthvitals.model.TimestampedStressPoint
import com.chritter.healthvitals.model.TimestampedTempPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class StressGapKind {
    OFF_WRIST,
    CHARGING,
    NO_DATA,
    CALIBRATING
}

@Immutable
internal data class StressGapBand(
    val startMs: Long,
    val endMs: Long,
    val kind: StressGapKind
)

private fun VitalsGapReason.toStressGapKind(): StressGapKind = when (this) {
    VitalsGapReason.CHARGING -> StressGapKind.CHARGING
    VitalsGapReason.OFF_WRIST -> StressGapKind.OFF_WRIST
    VitalsGapReason.NO_DATA -> StressGapKind.NO_DATA
}

@Immutable
private data class VisualStressBand(
    val gap: StressGapBand,
    val xStart: Float,
    val xEnd: Float
)

@Immutable
internal data class StressPlotPoint(
    val timeMs: Long,
    val score: Float
)

@Immutable
internal data class PreparedStressChartData(
    val gaps: List<StressGapBand>,
    val segments: List<List<StressPlotPoint>>,
    val validSortedPoints: List<TimestampedStressPoint>
)

@Immutable
private data class StressGapStyle(
    val bandBg: Color,
    val borderColor: Color,
    val badgeBg: Color,
    val badgeBorder: Color,
    val iconColor: Color
)

@Immutable
private data class StressTooltipData(
    val title: String,
    val detail: String,
    val color: Color
)

@Immutable
private data class StressTierLabelInfo(
    val scoreRef: Int,
    val layout: TextLayoutResult
)

@Immutable
private data class StressAxisTickLayout(
    val layout: TextLayoutResult,
    val textW: Float,
    val index: Int
)

private val ChargingIconColor = Color(0xFFFBBF24)
private val OffWristAccent = Color(0xFF94A3B8)
private val NoDataAccent = Color(0xFF71717A)
private val CalibratingAccent = Color(0xFFA5B4FC)
private val GridColor = Color(0xFF2C2C2E)
private val MutedGrey = Color(0xFF8E8E93)

private val ChargingGapStyle = StressGapStyle(
    bandBg = Color(0x2AF59E0B),
    borderColor = Color(0x88F59E0B),
    badgeBg = Color(0x33F59E0B),
    badgeBorder = Color(0x90F59E0B),
    iconColor = ChargingIconColor
)

private val OffWristGapStyle = StressGapStyle(
    bandBg = Color(0x2064748B),
    borderColor = Color(0x7594A3B8),
    badgeBg = Color(0x2E64748B),
    badgeBorder = Color(0x8094A3B8),
    iconColor = Color(0xFFCBD5E1)
)

private val NoDataGapStyle = StressGapStyle(
    bandBg = Color(0x1652525B),
    borderColor = Color(0x5571717A),
    badgeBg = Color(0x2452525B),
    badgeBorder = Color(0x6671717A),
    iconColor = Color(0xFFA1A1AA)
)

private val CalibratingGapStyle = StressGapStyle(
    bandBg = Color(0x1C6366F1),
    borderColor = Color(0x66818CF8),
    badgeBg = Color(0x286366F1),
    badgeBorder = Color(0x80818CF8),
    iconColor = CalibratingAccent
)

private fun subtractStressGaps(
    base: List<StressGapBand>,
    subtractors: List<StressGapBand>,
    kind: StressGapKind
): List<StressGapBand> {
    if (base.isEmpty()) return emptyList()
    if (subtractors.isEmpty()) return base
    val result = ArrayList<StressGapBand>(base.size)
    for (item in base) {
        var pieces = listOf(item.startMs to item.endMs)
        for (sub in subtractors) {
            val nextPieces = ArrayList<Pair<Long, Long>>()
            for ((s, e) in pieces) {
                if (sub.endMs <= s || sub.startMs >= e) {
                    nextPieces.add(s to e)
                } else {
                    if (sub.startMs > s) nextPieces.add(s to sub.startMs)
                    if (sub.endMs < e) nextPieces.add(sub.endMs to e)
                }
            }
            pieces = nextPieces
        }
        for ((s, e) in pieces) {
            if (e > s) result.add(StressGapBand(s, e, kind))
        }
    }
    return result
}

private fun mergeAndNormalizeStressGaps(rawGaps: List<StressGapBand>): List<StressGapBand> {
    if (rawGaps.isEmpty()) return emptyList()

    fun mergeSameReason(list: List<StressGapBand>): List<StressGapBand> {
        if (list.isEmpty()) return emptyList()
        val sorted = list.sortedBy { it.startMs }
        val merged = ArrayList<StressGapBand>(sorted.size)
        merged.add(sorted[0])
        for (i in 1 until sorted.size) {
            val curr = sorted[i]
            val prev = merged[merged.lastIndex]
            if (curr.startMs <= prev.endMs + 60_000L) {
                merged[merged.lastIndex] = prev.copy(endMs = maxOf(prev.endMs, curr.endMs))
            } else {
                merged.add(curr)
            }
        }
        return merged
    }

    val charging = mergeSameReason(rawGaps.filter { it.kind == StressGapKind.CHARGING })
        .toMutableList()
    val rawOffWrist = mergeSameReason(rawGaps.filter { it.kind == StressGapKind.OFF_WRIST })

    // Subtract charging windows from off-wrist windows so bands never stack on top of each other
    val trimmedOffWrist = subtractStressGaps(rawOffWrist, charging, StressGapKind.OFF_WRIST)

    // Absorb brief off-wrist transition slivers (<= 3 min) touching a charging band into charging
    val sliverThresholdMs = 3 * 60 * 1000L
    val touchToleranceMs = 60_000L
    val keptOffWrist = ArrayList<StressGapBand>()
    for (off in trimmedOffWrist) {
        val durationMs = off.endMs - off.startMs
        if (durationMs <= sliverThresholdMs) {
            val adjIdx = charging.indexOfFirst { chg ->
                off.endMs >= chg.startMs - touchToleranceMs && off.startMs <= chg.endMs + touchToleranceMs
            }
            if (adjIdx >= 0) {
                val chg = charging[adjIdx]
                charging[adjIdx] = chg.copy(
                    startMs = minOf(chg.startMs, off.startMs),
                    endMs = maxOf(chg.endMs, off.endMs)
                )
                continue
            }
        }
        keptOffWrist.add(off)
    }

    val finalCharging = mergeSameReason(charging)
    val powerGaps = ArrayList<StressGapBand>(finalCharging.size + keptOffWrist.size).apply {
        addAll(finalCharging)
        addAll(keptOffWrist)
    }

    val rawNoData = mergeSameReason(rawGaps.filter { it.kind == StressGapKind.NO_DATA })
    val keptNoData = subtractStressGaps(rawNoData, powerGaps, StressGapKind.NO_DATA)
    val solidGaps = ArrayList<StressGapBand>(powerGaps.size + keptNoData.size).apply {
        addAll(powerGaps)
        addAll(keptNoData)
    }

    val rawCalibrating = mergeSameReason(rawGaps.filter { it.kind == StressGapKind.CALIBRATING })
    val keptCalibrating = subtractStressGaps(rawCalibrating, solidGaps, StressGapKind.CALIBRATING)

    val combined = ArrayList<StressGapBand>(solidGaps.size + keptCalibrating.size)
    combined.addAll(solidGaps)
    combined.addAll(keptCalibrating)
    combined.sortBy { it.startMs }
    return combined
}

private fun resolveVisualStressBands(
    gaps: List<StressGapBand>,
    windowStartMs: Long,
    windowEndMs: Long,
    padLeft: Float,
    plotW: Float,
    minBandW: Float,
    isLiveActive: Boolean,
    liveRightMarginPx: Float,
    xForTime: (Long) -> Float
): List<VisualStressBand> {
    if (gaps.isEmpty()) return emptyList()
    val rightEdge = padLeft + plotW
    val maxHistoricalRight = if (isLiveActive) {
        (rightEdge - liveRightMarginPx).coerceAtLeast(padLeft + minBandW)
    } else {
        rightEdge
    }

    val resolved = ArrayList<VisualStressBand>(gaps.size)
    for (gap in gaps) {
        val rawStart = xForTime(gap.startMs).coerceIn(padLeft, rightEdge)
        val rawEnd = xForTime(gap.endMs).coerceIn(rawStart, rightEdge)
        val isLiveTail = gap.endMs >= windowEndMs - 60_000L && (!isLiveActive || gap.kind == StressGapKind.CALIBRATING)
        val bandMaxRight = if (isLiveTail) rightEdge else maxHistoricalRight

        var xStart: Float
        var xEnd: Float
        if (rawEnd - rawStart < minBandW) {
            if (isLiveTail) {
                xEnd = rawEnd.coerceAtMost(rightEdge)
                xStart = (xEnd - minBandW).coerceAtLeast(padLeft)
            } else if (gap.startMs <= windowStartMs + 60_000L) {
                xStart = rawStart.coerceAtLeast(padLeft)
                xEnd = (xStart + minBandW).coerceAtMost(bandMaxRight)
            } else {
                val mid = (rawStart + rawEnd) / 2f
                xStart = (mid - minBandW / 2f).coerceIn(
                    padLeft,
                    (bandMaxRight - minBandW).coerceAtLeast(padLeft)
                )
                xEnd = (xStart + minBandW).coerceAtMost(bandMaxRight)
            }
        } else {
            xStart = rawStart
            xEnd = if (isLiveTail) rawEnd else rawEnd.coerceAtMost(bandMaxRight).coerceAtLeast(rawStart)
        }

        if (resolved.isNotEmpty()) {
            val prev = resolved[resolved.lastIndex]
            if (xStart < prev.xEnd) {
                if (prev.gap.kind == gap.kind) {
                    resolved[resolved.lastIndex] = prev.copy(
                        gap = prev.gap.copy(endMs = maxOf(prev.gap.endMs, gap.endMs)),
                        xEnd = maxOf(prev.xEnd, xEnd)
                    )
                    continue
                } else {
                    xStart = prev.xEnd
                    xEnd = maxOf(xEnd, (xStart + minBandW).coerceAtMost(bandMaxRight))
                }
            }
        }

        if (xEnd - xStart >= 1f) {
            resolved.add(VisualStressBand(gap = gap, xStart = xStart, xEnd = xEnd))
        }
    }
    return resolved
}

private fun isInsideExplicitGap(tMs: Long, gaps: List<StressGapBand>): Boolean {
    for (i in gaps.indices) {
        val g = gaps[i]
        if (tMs >= g.startMs && tMs <= g.endMs) return true
    }
    return false
}

private fun crossesExplicitGap(t1: Long, t2: Long, gaps: List<StressGapBand>): Boolean {
    val lo = minOf(t1, t2)
    val hi = maxOf(t1, t2)
    for (i in gaps.indices) {
        val g = gaps[i]
        if (g.endMs > lo && g.startMs < hi) return true
    }
    return false
}

private fun findClosestStressPoint(
    sortedPoints: List<TimestampedStressPoint>,
    targetMs: Long
): TimestampedStressPoint? {
    if (sortedPoints.isEmpty()) return null
    var low = 0
    var high = sortedPoints.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        val midTime = sortedPoints[mid].timestampMs
        when {
            midTime < targetMs -> low = mid + 1
            midTime > targetMs -> high = mid - 1
            else -> return sortedPoints[mid]
        }
    }
    if (low >= sortedPoints.size) return sortedPoints.last()
    if (high < 0) return sortedPoints.first()
    val before = sortedPoints[high]
    val after = sortedPoints[low]
    return if (abs(targetMs - before.timestampMs) <= abs(after.timestampMs - targetMs)) {
        before
    } else {
        after
    }
}

private fun sampleStressScoreAtTime(
    segments: List<List<StressPlotPoint>>,
    targetMs: Long
): Float? {
    for (seg in segments) {
        if (seg.isEmpty()) continue
        if (targetMs < seg.first().timeMs || targetMs > seg.last().timeMs) continue
        if (seg.size == 1) return seg[0].score
        var low = 0
        var high = seg.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTime = seg[mid].timeMs
            when {
                midTime < targetMs -> low = mid + 1
                midTime > targetMs -> high = mid - 1
                else -> return seg[mid].score
            }
        }
        val p1 = seg[high.coerceIn(0, seg.lastIndex)]
        val p2 = seg[low.coerceIn(0, seg.lastIndex)]
        val span = (p2.timeMs - p1.timeMs).coerceAtLeast(1L).toFloat()
        val frac = ((targetMs - p1.timeMs).toFloat() / span).coerceIn(0f, 1f)
        return p1.score + (p2.score - p1.score) * frac
    }
    return null
}

internal fun prepareStressChartData(
    points: List<TimestampedStressPoint>,
    timestampedSkinTempPoints: List<TimestampedTempPoint>,
    isWatchOnWrist: Boolean,
    isCharging: Boolean,
    windowStartMs: Long,
    windowEndMs: Long,
    timelineHours: Int,
    gapLimitMs: Long,
    statusIntervals: List<DeviceStatusInterval>,
    isCalibrating: Boolean = false
): PreparedStressChartData {
    // 1. Unified Gaps (Off-Wrist vs Charging) + live-state safeguard
    val unified = calculateUnifiedChartGaps(
        stressPoints = points,
        tempPoints = timestampedSkinTempPoints,
        isWatchOnWrist = isWatchOnWrist,
        isCharging = isCharging,
        windowStartMs = windowStartMs,
        windowEndMs = windowEndMs,
        gapLimitMs = gapLimitMs,
        statusIntervals = statusIntervals
    ).mapNotNull { g ->
        val s = g.startMs.coerceIn(windowStartMs, windowEndMs)
        val e = g.endMs.coerceIn(windowStartMs, windowEndMs)
        if (e > s) StressGapBand(s, e, g.reason.toStressGapKind()) else null
    }.toMutableList()

    // Single-pass filter of valid on-wrist stress points (also reused for O(log N) scrubbing)
    val validInWindow = ArrayList<TimestampedStressPoint>()
    var lastValidStressMs: Long? = null
    for (pt in points) {
        val ts = pt.timestampMs
        if (ts in windowStartMs..windowEndMs && pt.isOnWrist && !pt.isCharging) {
            validInWindow.add(pt)
            if (lastValidStressMs == null || ts > lastValidStressMs) {
                lastValidStressMs = ts
            }
        }
    }
    validInWindow.sortBy { it.timestampMs }

    if (isCharging || !isWatchOnWrist) {
        val liveKind = if (isCharging) StressGapKind.CHARGING else StressGapKind.OFF_WRIST
        val hasLiveTail = unified.any { it.endMs >= windowEndMs - 60_000L && it.kind == liveKind }
        if (!hasLiveTail) {
            var lastValidTempMs: Long? = null
            for (tp in timestampedSkinTempPoints) {
                val ts = tp.timestampMs
                if (ts in windowStartMs..windowEndMs && tp.isOnWrist && !tp.isCharging) {
                    if (lastValidTempMs == null || ts > lastValidTempMs) {
                        lastValidTempMs = ts
                    }
                }
            }
            val lastGapEndMs = unified.maxOfOrNull { it.endMs }
            val anchorStart = listOfNotNull(lastValidStressMs, lastValidTempMs, lastGapEndMs)
                .maxOrNull()
                ?: (windowEndMs - 60_000L)
            val safeStart = anchorStart.coerceIn(
                windowStartMs,
                (windowEndMs - 1_000L).coerceAtLeast(windowStartMs)
            )
            if (windowEndMs > safeStart) {
                unified.add(StressGapBand(safeStart, windowEndMs, liveKind))
            }
        }
    }

    val explicitPowerGaps = mergeAndNormalizeStressGaps(unified)

    // 1b. Stress-specific calibrating spans: when valid on-wrist skin temp readings exist over a
    //     long active stretch where stress/HRV points are completely missing, indicate calibrating
    //     explicitly instead of leaving a silent empty hole or interpolating across hours.
    val validTempTimes = ArrayList<Long>()
    for (tp in timestampedSkinTempPoints) {
        val ts = tp.timestampMs
        if (ts in windowStartMs..windowEndMs &&
            tp.isOnWrist &&
            !tp.isCharging &&
            tp.tempF > 0f &&
            !isInsideExplicitGap(ts, explicitPowerGaps)
        ) {
            validTempTimes.add(ts)
        }
    }
    validTempTimes.sort()

    fun hasTempInRange(loMs: Long, hiMs: Long): Boolean {
        if (validTempTimes.isEmpty() || hiMs < loMs) return false
        var low = 0
        var high = validTempTimes.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val t = validTempTimes[mid]
            when {
                t < loMs -> low = mid + 1
                t > hiMs -> high = mid - 1
                else -> return true
            }
        }
        return false
    }

    val calibratingGaps = ArrayList<StressGapBand>()
    val isLiveActiveForCal = isWatchOnWrist && !isCharging
    val liveCalThresholdMs = 5 * 60_000L
    if (windowEndMs > windowStartMs && (validTempTimes.isNotEmpty() || (isLiveActiveForCal && isCalibrating))) {
        val stressMissingThresholdMs = maxOf(gapLimitMs * 2L, 60 * 60_000L)
        val activeSpans = ArrayList<Pair<Long, Long>>(explicitPowerGaps.size + 1)
        var spanCursor = windowStartMs
        for (g in explicitPowerGaps) {
            if (g.startMs > spanCursor) {
                activeSpans.add(spanCursor to g.startMs)
            }
            spanCursor = maxOf(spanCursor, g.endMs)
        }
        if (windowEndMs > spanCursor) {
            activeSpans.add(spanCursor to windowEndMs)
        }

        for ((spanStart, spanEnd) in activeSpans) {
            val isLiveTrailingSpan = isLiveActiveForCal && isCalibrating && spanEnd == windowEndMs
            val hasTempInSpan = hasTempInRange(spanStart, spanEnd)
            if (!hasTempInSpan && !isLiveTrailingSpan) continue

            val spanStress = validInWindow.filter { it.timestampMs in spanStart..spanEnd }
            if (spanStress.isEmpty()) {
                val calStart = when {
                    spanStart > windowStartMs -> spanStart
                    hasTempInSpan -> validTempTimes.firstOrNull { it in spanStart..spanEnd } ?: spanStart
                    else -> null
                }
                if (calStart != null) {
                    val dur = spanEnd - calStart
                    val meetsTempThreshold = hasTempInSpan && dur >= stressMissingThresholdMs
                    val meetsLiveCalThreshold = isLiveTrailingSpan && dur >= liveCalThresholdMs
                    if (meetsTempThreshold || meetsLiveCalThreshold) {
                        calibratingGaps.add(StressGapBand(calStart, spanEnd, StressGapKind.CALIBRATING))
                    }
                }
            } else {
                val firstStressMs = spanStress.first().timestampMs
                val leadStart = if (spanStart > windowStartMs) {
                    spanStart
                } else {
                    validTempTimes.firstOrNull { it in spanStart until firstStressMs }
                }
                val leadEnd = firstStressMs - 1L
                if (leadStart != null &&
                    leadEnd - leadStart >= stressMissingThresholdMs &&
                    hasTempInRange(leadStart, firstStressMs)
                ) {
                    calibratingGaps.add(StressGapBand(leadStart, leadEnd, StressGapKind.CALIBRATING))
                }

                for (i in 0 until spanStress.lastIndex) {
                    val s1 = spanStress[i].timestampMs
                    val s2 = spanStress[i + 1].timestampMs
                    val midStart = s1 + 1L
                    val midEnd = s2 - 1L
                    if (midEnd - midStart >= stressMissingThresholdMs &&
                        hasTempInRange(midStart, midEnd)
                    ) {
                        calibratingGaps.add(StressGapBand(midStart, midEnd, StressGapKind.CALIBRATING))
                    }
                }

                val lastStressMs = spanStress.last().timestampMs
                val trailStart = lastStressMs + 1L
                val trailDur = spanEnd - trailStart
                val meetsTrailTemp = trailDur >= stressMissingThresholdMs && hasTempInRange(trailStart, spanEnd)
                val meetsTrailLiveCal = isLiveTrailingSpan && trailDur >= liveCalThresholdMs
                if (meetsTrailTemp || meetsTrailLiveCal) {
                    calibratingGaps.add(StressGapBand(trailStart, spanEnd, StressGapKind.CALIBRATING))
                }
            }
        }
    }

    val gaps = if (calibratingGaps.isEmpty()) {
        explicitPowerGaps
    } else {
        mergeAndNormalizeStressGaps(explicitPowerGaps + calibratingGaps)
    }

    // 2. Gap-aware O(N) bucket aggregation (never averages readings across charging/off-wrist breaks)
    val bucketMinutes = if (timelineHours <= 6) 5 else 15
    val bucketDurationMs = bucketMinutes * 60 * 1000L
    val bucketsCount = ((timelineHours * 60) / bucketMinutes).coerceAtLeast(1)

    val bucketsWithData = ArrayList<StressPlotPoint>()
    var curBucketIdx = -1
    var curScoreSum = 0.0
    var curTimeSum = 0L
    var curCount = 0
    var lastAddedTime = Long.MIN_VALUE

    fun flushBucket() {
        if (curCount > 0) {
            val avgScore = (curScoreSum / curCount).toFloat()
            val avgTime = curTimeSum / curCount
            if (!isInsideExplicitGap(avgTime, gaps)) {
                bucketsWithData.add(StressPlotPoint(avgTime, avgScore))
            }
            curScoreSum = 0.0
            curTimeSum = 0L
            curCount = 0
        }
    }

    for (pt in validInWindow) {
        val ts = pt.timestampMs
        if (isInsideExplicitGap(ts, gaps)) continue
        val bIdx = ((ts - windowStartMs) / bucketDurationMs).toInt().coerceIn(0, bucketsCount - 1)
        val crossedGap = curCount > 0 && crossesExplicitGap(lastAddedTime, ts, gaps)
        if (bIdx != curBucketIdx || crossedGap) {
            flushBucket()
            curBucketIdx = bIdx
        }
        curScoreSum += pt.stressScore.toDouble()
        curTimeSum += ts
        curCount++
        lastAddedTime = ts
    }
    flushBucket()

    // 3. 3-point rolling smoothing constrained to nearby readings without bleeding across gaps
    val smoothedPoints = List(bucketsWithData.size) { idx ->
        val pt = bucketsWithData[idx]
        var sum = pt.score
        var count = 1
        if (idx > 0) {
            val prev = bucketsWithData[idx - 1]
            if (pt.timeMs - prev.timeMs <= gapLimitMs && !crossesExplicitGap(prev.timeMs, pt.timeMs, gaps)) {
                sum += prev.score
                count++
            }
        }
        if (idx < bucketsWithData.lastIndex) {
            val next = bucketsWithData[idx + 1]
            if (next.timeMs - pt.timeMs <= gapLimitMs && !crossesExplicitGap(pt.timeMs, next.timeMs, gaps)) {
                sum += next.score
                count++
            }
        }
        pt.copy(score = sum / count.toFloat())
    }

    // 4. Build continuous segments: break strictly on explicit gaps, interpolate sparse on-wrist spans
    val segments = ArrayList<MutableList<StressPlotPoint>>()
    var currentSegment: MutableList<StressPlotPoint>? = null
    var lastRealPt: StressPlotPoint? = null

    for (pt in smoothedPoints) {
        if (isInsideExplicitGap(pt.timeMs, gaps)) {
            currentSegment = null
            lastRealPt = null
            continue
        }
        val prev = lastRealPt
        if (currentSegment == null || prev == null || crossesExplicitGap(prev.timeMs, pt.timeMs, gaps)) {
            currentSegment = ArrayList<StressPlotPoint>().apply { add(pt) }
            segments.add(currentSegment)
        } else {
            val spanMs = pt.timeMs - prev.timeMs
            if (spanMs > bucketDurationMs * 2L) {
                var midTime = prev.timeMs + bucketDurationMs
                while (midTime < pt.timeMs - bucketDurationMs / 2L) {
                    if (!isInsideExplicitGap(midTime, gaps)) {
                        val frac = (midTime - prev.timeMs).toFloat() / spanMs.toFloat()
                        val interpScore = prev.score + (pt.score - prev.score) * frac
                        currentSegment.add(StressPlotPoint(midTime, interpScore))
                    }
                    midTime += bucketDurationMs
                }
            }
            currentSegment.add(pt)
        }
        lastRealPt = pt
    }

    // 5. Anchor live on-wrist tip cleanly to windowEndMs so the glowing dot aligns with Skin Temp
    if (isWatchOnWrist && !isCharging && !isInsideExplicitGap(windowEndMs, gaps)) {
        val latestValid = validInWindow.lastOrNull { !isInsideExplicitGap(it.timestampMs, gaps) }
        val lastSeg = segments.lastOrNull()
        val lastSegPt = lastSeg?.lastOrNull()
        if (lastSeg != null && lastSegPt != null && !crossesExplicitGap(lastSegPt.timeMs, windowEndMs, gaps)) {
            if (windowEndMs > lastSegPt.timeMs + 1_000L) {
                val liveScore = if (latestValid != null && latestValid.timestampMs >= lastSegPt.timeMs) {
                    latestValid.stressScore.toFloat()
                } else {
                    lastSegPt.score
                }
                lastSeg.add(StressPlotPoint(windowEndMs, liveScore))
            }
        } else if (latestValid != null && !crossesExplicitGap(latestValid.timestampMs, windowEndMs, gaps)) {
            segments.add(mutableListOf(StressPlotPoint(windowEndMs, latestValid.stressScore.toFloat())))
        }
    }

    // 6. Anchor segment endpoints flush to adjacent gap boundaries (unless separated by a true dropout)
    val anchorWindowMs = maxOf(gapLimitMs, 60 * 60_000L)
    for (gap in gaps) {
        val prevSeg = segments.lastOrNull { it.isNotEmpty() && it.last().timeMs < gap.startMs }
        if (prevSeg != null) {
            val lastPt = prevSeg.last()
            if (gap.startMs - lastPt.timeMs in 1L..anchorWindowMs &&
                !crossesExplicitGap(lastPt.timeMs, gap.startMs, gaps)
            ) {
                prevSeg.add(StressPlotPoint(gap.startMs, lastPt.score))
            }
        }

        val nextSeg = segments.firstOrNull { it.isNotEmpty() && it.first().timeMs > gap.endMs }
        if (nextSeg != null) {
            val firstPt = nextSeg.first()
            if (firstPt.timeMs - gap.endMs in 1L..anchorWindowMs &&
                !crossesExplicitGap(gap.endMs, firstPt.timeMs, gaps)
            ) {
                nextSeg.add(0, StressPlotPoint(gap.endMs, firstPt.score))
            }
        }
    }

    return PreparedStressChartData(
        gaps = gaps,
        segments = segments,
        validSortedPoints = validInWindow
    )
}

private fun DrawScope.drawStressChargingBoltIcon(
    center: Offset,
    sizePx: Float,
    color: Color,
    boltPath: Path
) {
    val cx = center.x
    val cy = center.y
    val s = sizePx
    boltPath.reset()
    boltPath.moveTo(cx + 0.08f * s, cy - 0.50f * s)
    boltPath.lineTo(cx - 0.36f * s, cy + 0.06f * s)
    boltPath.lineTo(cx - 0.02f * s, cy + 0.06f * s)
    boltPath.lineTo(cx - 0.14f * s, cy + 0.50f * s)
    boltPath.lineTo(cx + 0.36f * s, cy - 0.08f * s)
    boltPath.lineTo(cx + 0.02f * s, cy - 0.08f * s)
    boltPath.close()
    drawPath(path = boltPath, color = color)
}

private fun DrawScope.drawStressCalibratingWaveIcon(
    center: Offset,
    sizePx: Float,
    color: Color,
    wavePath: Path
) {
    val cx = center.x
    val cy = center.y
    val s = sizePx
    val strokeW = (s * 0.14f).coerceAtLeast(1.2.dp.toPx())
    wavePath.reset()
    wavePath.moveTo(cx - 0.44f * s, cy)
    wavePath.lineTo(cx - 0.18f * s, cy)
    wavePath.lineTo(cx - 0.06f * s, cy - 0.34f * s)
    wavePath.lineTo(cx + 0.08f * s, cy + 0.34f * s)
    wavePath.lineTo(cx + 0.20f * s, cy)
    wavePath.lineTo(cx + 0.44f * s, cy)
    drawPath(
        path = wavePath,
        color = color,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private fun DrawScope.drawStressOffWristWatchIcon(
    center: Offset,
    sizePx: Float,
    color: Color,
    cutoutColor: Color = Color(0xFF141418)
) {
    val cx = center.x
    val cy = center.y
    val s = sizePx
    val strokeW = (s * 0.11f).coerceAtLeast(1.1.dp.toPx())

    drawRoundRect(
        color = color,
        topLeft = Offset(cx - 0.17f * s, cy - 0.48f * s),
        size = Size(0.34f * s, 0.17f * s),
        cornerRadius = CornerRadius(0.06f * s, 0.06f * s)
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - 0.17f * s, cy + 0.31f * s),
        size = Size(0.34f * s, 0.17f * s),
        cornerRadius = CornerRadius(0.06f * s, 0.06f * s)
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(cx - 0.27f * s, cy - 0.29f * s),
        size = Size(0.54f * s, 0.58f * s),
        cornerRadius = CornerRadius(0.14f * s, 0.14f * s),
        style = Stroke(width = strokeW)
    )
    drawLine(
        color = color,
        start = Offset(cx + 0.34f * s, cy - 0.08f * s),
        end = Offset(cx + 0.34f * s, cy + 0.08f * s),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
    drawLine(
        color = cutoutColor,
        start = Offset(cx - 0.42f * s, cy - 0.42f * s),
        end = Offset(cx + 0.42f * s, cy + 0.42f * s),
        strokeWidth = strokeW * 2.1f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = color,
        start = Offset(cx - 0.42f * s, cy - 0.42f * s),
        end = Offset(cx + 0.42f * s, cy + 0.42f * s),
        strokeWidth = strokeW * 1.15f,
        cap = StrokeCap.Round
    )
}

@Composable
fun LiveStress24hChart(
    points: List<TimestampedStressPoint>,
    timestampedSkinTempPoints: List<TimestampedTempPoint> = emptyList(),
    isWatchOnWrist: Boolean = true,
    isCharging: Boolean = false,
    isCalibrating: Boolean,
    timelineHours: Int = 6,
    statusIntervals: List<DeviceStatusInterval> = emptyList(),
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()

    // Read only in pointerInput and Canvas draw phase (never triggers recomposition during scrub)
    val touchXState = remember { mutableStateOf<Float?>(null) }

    val latestDataMs = remember(points, timestampedSkinTempPoints) {
        maxOf(
            points.maxOfOrNull { it.timestampMs } ?: 0L,
            timestampedSkinTempPoints.maxOfOrNull { it.timestampMs } ?: 0L
        )
    }

    val nowMs = remember(latestDataMs, timelineHours) {
        maxOf(System.currentTimeMillis(), latestDataMs)
    }

    val windowStartMs = remember(nowMs, timelineHours) {
        nowMs - timelineHours * 3600 * 1000L
    }
    val windowEndMs = nowMs

    // Matches SkinTemp24hChart exactly so both charts always agree on gap bands
    val gapLimitMs = remember(timelineHours) {
        if (timelineHours <= 6) 15 * 60 * 1000L else 30 * 60 * 1000L
    }

    // Heavy data slicing, gap calculation, bucketing, and interpolation run off the main thread
    var preparedData by remember { mutableStateOf<PreparedStressChartData?>(null) }
    LaunchedEffect(
        points,
        timestampedSkinTempPoints,
        isWatchOnWrist,
        isCharging,
        isCalibrating,
        windowStartMs,
        windowEndMs,
        timelineHours,
        gapLimitMs,
        statusIntervals
    ) {
        preparedData = withContext(Dispatchers.Default) {
            prepareStressChartData(
                points = points,
                timestampedSkinTempPoints = timestampedSkinTempPoints,
                isWatchOnWrist = isWatchOnWrist,
                isCharging = isCharging,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                timelineHours = timelineHours,
                gapLimitMs = gapLimitMs,
                statusIntervals = statusIntervals,
                isCalibrating = isCalibrating
            )
        }
    }

    // Pre-measure static tier labels once
    val tierLabelLayouts = remember(textMeasurer) {
        listOf(
            StressTier.HIGH to 88,
            StressTier.MODERATE to 65,
            StressTier.LOW to 40,
            StressTier.RELAXED to 12
        ).map { (tier, scoreRef) ->
            StressTierLabelInfo(
                scoreRef = scoreRef,
                layout = textMeasurer.measure(
                    text = tier.label,
                    style = TextStyle(
                        color = tier.color,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Start
                    )
                )
            )
        }
    }

    // Pre-format & pre-measure X-axis time ticks only when the window changes
    val axisTickLayouts = remember(windowStartMs, windowEndMs, textMeasurer) {
        val cal = Calendar.getInstance()
        val hourFmt = SimpleDateFormat("h a", Locale.US)
        val hourMinFmt = SimpleDateFormat("h:mm a", Locale.US)
        List(4) { idx ->
            val tMs = windowStartMs + (windowEndMs - windowStartMs) * idx / 3
            cal.timeInMillis = tMs
            val labelStr = if (cal.get(Calendar.MINUTE) == 0) {
                hourFmt.format(cal.time)
            } else {
                hourMinFmt.format(cal.time)
            }
            val layout = textMeasurer.measure(
                text = labelStr,
                style = TextStyle(
                    color = MutedGrey,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                ),
                maxLines = 1,
                softWrap = false
            )
            StressAxisTickLayout(
                layout = layout,
                textW = layout.size.width.toFloat(),
                index = idx
            )
        }
    }

    // Pre-measure static calibrating label once
    val calibratingBandLabelLayout = remember(textMeasurer) {
        textMeasurer.measure(
            text = "Calibrating",
            style = TextStyle(
                color = CalibratingAccent.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            ),
            maxLines = 1,
            softWrap = false
        )
    }

    // Reusable main-thread draw objects (zero allocations per frame)
    val tooltipTimeFormat = remember { SimpleDateFormat("h:mm a", Locale.US) }
    val strokePath = remember { Path() }
    val areaPath = remember { Path() }
    val stubAreaPath = remember { Path() }
    val boltPath = remember { Path() }

    // Directional gesture handling: yields immediately on vertical scroll so LazyColumn never locks up
    val pointerModifier = Modifier.pointerInput(Unit) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var totalDx = 0f
            var totalDy = 0f
            var isHorizontalScrub = false
            var isVerticalScroll = false

            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break

                if (!change.pressed) {
                    if (isHorizontalScrub) {
                        touchXState.value = null
                    } else if (!isVerticalScroll && !change.isConsumed) {
                        val tappedX = change.position.x
                        val prevX = touchXState.value
                        touchXState.value = if (prevX != null && abs(prevX - tappedX) < touchSlop) {
                            null
                        } else {
                            tappedX
                        }
                    }
                    break
                }

                val delta = change.positionChange()
                totalDx += delta.x
                totalDy += delta.y

                if (!isHorizontalScrub && !isVerticalScroll) {
                    val absDx = abs(totalDx)
                    val absDy = abs(totalDy)
                    if (absDx > touchSlop || absDy > touchSlop) {
                        if (absDx > absDy * 1.25f) {
                            isHorizontalScrub = true
                            change.consume()
                            touchXState.value = change.position.x
                        } else {
                            // Vertical gesture: dismiss any active tooltip and yield cleanly to LazyColumn
                            isVerticalScroll = true
                            touchXState.value = null
                            break
                        }
                    }
                } else if (isHorizontalScrub) {
                    change.consume()
                    touchXState.value = change.position.x
                }
            }
        }
    }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {}
        ) {
            val w = size.width
            val h = size.height

            val padLeft = 8.dp.toPx()
            val padRight = 108.dp.toPx()
            val padTop = 24.dp.toPx()
            val padBottom = 26.dp.toPx()

            val plotW = (w - padLeft - padRight).coerceAtLeast(1f)
            val plotH = (h - padTop - padBottom).coerceAtLeast(1f)
            val windowSpan = (windowEndMs - windowStartMs).coerceAtLeast(1L).toFloat()

            fun xForTime(tMs: Long): Float {
                val progress = ((tMs - windowStartMs).toFloat() / windowSpan).coerceIn(0f, 1f)
                return padLeft + progress * plotW
            }

            fun yForScore(score: Float): Float {
                val norm = (score / 100f).coerceIn(0f, 1f)
                return padTop + plotH * (1f - norm)
            }

            // 1. Horizontal Grid Reference Lines & Right-Aligned Tier Labels
            listOf(100f, 76f, 56f, 26f, 0f).forEach { scoreVal ->
                val yPos = yForScore(scoreVal)
                drawLine(
                    color = GridColor,
                    start = Offset(padLeft, yPos),
                    end = Offset(padLeft + plotW, yPos),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val labelLeftX = padLeft + plotW + 10.dp.toPx()
            for (tierInfo in tierLabelLayouts) {
                val yPos = yForScore(tierInfo.scoreRef.toFloat())
                drawText(
                    textLayoutResult = tierInfo.layout,
                    topLeft = Offset(
                        x = labelLeftX,
                        y = yPos - (tierInfo.layout.size.height / 2f)
                    )
                )
            }

            val data = preparedData
            val gaps = data?.gaps ?: emptyList()
            val segments = data?.segments ?: emptyList()
            val isLiveActive = isWatchOnWrist && !isCharging

            // 2. Resolve Visual Gap Bands (Off-Wrist vs Charging) + Non-Overlapping Icon Badges
            val dashPx = 4.dp.toPx()
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx))
            val minBandW = 10.dp.toPx()
            val liveRightMarginPx = 5.dp.toPx()

            val resolvedBands = resolveVisualStressBands(
                gaps = gaps,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                padLeft = padLeft,
                plotW = plotW,
                minBandW = minBandW,
                isLiveActive = isLiveActive,
                liveRightMarginPx = liveRightMarginPx,
                xForTime = ::xForTime
            )

            val badgeRadius = 8.5.dp.toPx()
            val badgeCenterY = padTop - 11.dp.toPx()
            val badgeIconSize = 11.dp.toPx()
            val minCx = padLeft + badgeRadius
            val maxCx = (padLeft + plotW - badgeRadius).coerceAtLeast(minCx)
            val minBadgeSpacing = badgeRadius * 2f + 2.dp.toPx()

            // Two-pass de-overlapping so adjacent Charging and Off-Wrist bands both keep their icons
            val badgeCenters = FloatArray(resolvedBands.size) { idx ->
                val band = resolvedBands[idx]
                ((band.xStart + band.xEnd) / 2f).coerceIn(minCx, maxCx)
            }
            for (i in 1 until badgeCenters.size) {
                if (badgeCenters[i] < badgeCenters[i - 1] + minBadgeSpacing) {
                    badgeCenters[i] = badgeCenters[i - 1] + minBadgeSpacing
                }
            }
            if (badgeCenters.isNotEmpty() && badgeCenters.last() > maxCx) {
                badgeCenters[badgeCenters.lastIndex] = maxCx
                for (i in badgeCenters.lastIndex - 1 downTo 0) {
                    if (badgeCenters[i] > badgeCenters[i + 1] - minBadgeSpacing) {
                        badgeCenters[i] = badgeCenters[i + 1] - minBadgeSpacing
                    }
                }
            }

            var lastDrawnBadgeX = -Float.MAX_VALUE
            for (idx in resolvedBands.indices) {
                val band = resolvedBands[idx]
                val bandW = (band.xEnd - band.xStart).coerceAtLeast(1f)
                val style = when (band.gap.kind) {
                    StressGapKind.CHARGING -> ChargingGapStyle
                    StressGapKind.OFF_WRIST -> OffWristGapStyle
                    StressGapKind.NO_DATA -> NoDataGapStyle
                    StressGapKind.CALIBRATING -> CalibratingGapStyle
                }

                drawRect(
                    color = style.bandBg,
                    topLeft = Offset(band.xStart, padTop),
                    size = Size(bandW, plotH)
                )
                drawLine(
                    color = style.borderColor,
                    start = Offset(band.xStart, padTop),
                    end = Offset(band.xStart, padTop + plotH),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )
                drawLine(
                    color = style.borderColor,
                    start = Offset(band.xEnd, padTop),
                    end = Offset(band.xEnd, padTop + plotH),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )

                if (band.gap.kind == StressGapKind.CALIBRATING) {
                    val midY = yForScore(50f)
                    drawLine(
                        color = style.borderColor,
                        start = Offset(band.xStart, midY),
                        end = Offset(band.xEnd, midY),
                        strokeWidth = 1.25.dp.toPx(),
                        pathEffect = dashEffect
                    )
                    val labelW = calibratingBandLabelLayout.size.width.toFloat()
                    if (bandW >= labelW + 12.dp.toPx()) {
                        drawText(
                            textLayoutResult = calibratingBandLabelLayout,
                            topLeft = Offset(
                                x = band.xStart + (bandW - labelW) / 2f,
                                y = (midY - calibratingBandLabelLayout.size.height - 4.dp.toPx()).coerceAtLeast(padTop + 2.dp.toPx())
                            )
                        )
                    }
                }

                val badgeCenterX = badgeCenters[idx]
                if (badgeCenterX >= minCx - 0.5f &&
                    badgeCenterX <= maxCx + 0.5f &&
                    badgeCenterX - lastDrawnBadgeX >= minBadgeSpacing - 0.5f
                ) {
                    val badgeCenter = Offset(badgeCenterX, badgeCenterY)
                    drawCircle(color = style.badgeBg, radius = badgeRadius, center = badgeCenter)
                    drawCircle(
                        color = style.badgeBorder,
                        radius = badgeRadius,
                        center = badgeCenter,
                        style = Stroke(width = 0.9.dp.toPx())
                    )
                    when (band.gap.kind) {
                        StressGapKind.CHARGING -> drawStressChargingBoltIcon(
                            center = badgeCenter,
                            sizePx = badgeIconSize,
                            color = style.iconColor,
                            boltPath = boltPath
                        )
                        StressGapKind.OFF_WRIST -> drawStressOffWristWatchIcon(
                            center = badgeCenter,
                            sizePx = badgeIconSize,
                            color = style.iconColor
                        )
                        StressGapKind.NO_DATA -> drawLine(
                            color = style.iconColor,
                            start = Offset(badgeCenter.x - badgeIconSize * 0.35f, badgeCenter.y),
                            end = Offset(badgeCenter.x + badgeIconSize * 0.35f, badgeCenter.y),
                            strokeWidth = 1.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        StressGapKind.CALIBRATING -> drawStressCalibratingWaveIcon(
                            center = badgeCenter,
                            sizePx = badgeIconSize,
                            color = style.iconColor,
                            wavePath = boltPath
                        )
                    }
                    lastDrawnBadgeX = badgeCenterX
                }
            }

            // Build clean non-gap X strips using exact mapped [gap.startMs, gap.endMs] X coordinates
            // so strokes and area fills are decoupled from expanded minBandW = 10.dp visual bands
            // and nearby valid stress points aren't clipped off-screen.
            val nonGapStrips = ArrayList<Pair<Float, Float>>(gaps.size + 1)
            val plotRight = padLeft + plotW
            var stripCursor = padLeft
            for (gap in gaps) {
                val gapStartX = xForTime(gap.startMs).coerceIn(padLeft, plotRight)
                val gapEndX = xForTime(gap.endMs).coerceIn(gapStartX, plotRight)
                if (gapStartX > stripCursor + 0.5f) {
                    nonGapStrips.add(stripCursor to gapStartX)
                }
                stripCursor = maxOf(stripCursor, gapEndX)
            }
            if (plotRight > stripCursor + 0.5f) {
                nonGapStrips.add(stripCursor to plotRight)
            }

            // 3. Smooth Cubic Bezier Line & Vertical Gradient Fill Clipped Strictly to Non-Gap Strips
            val verticalBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFFFF6D24), // High
                    0.34f to Color(0xFFFCC01E), // Moderate
                    0.68f to Color(0xFF4CD964), // Low
                    1.00f to Color(0xFF38BDF8)  // Relaxed
                ),
                startY = padTop,
                endY = padTop + plotH
            )

            val areaBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFFFF6D24).copy(alpha = 0.36f),
                    0.34f to Color(0xFFFCC01E).copy(alpha = 0.24f),
                    0.68f to Color(0xFF4CD964).copy(alpha = 0.16f),
                    1.00f to Color(0xFF38BDF8).copy(alpha = 0.05f)
                ),
                startY = padTop,
                endY = padTop + plotH
            )

            val lineStroke = Stroke(
                width = 3.2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            val strokePadY = 4.dp.toPx()

            for ((stripLeft, stripRight) in nonGapStrips) {
                clipRect(
                    left = stripLeft,
                    top = padTop - strokePadY,
                    right = stripRight,
                    bottom = padTop + plotH + strokePadY
                ) {
                    for (segIdx in segments.indices) {
                        val seg = segments[segIdx]
                        if (seg.isEmpty()) continue

                        val segMinX = xForTime(seg.first().timeMs)
                        val segMaxX = xForTime(seg.last().timeMs)
                        if (segMaxX < stripLeft - 1f || segMinX > stripRight + 1f) continue

                        if (seg.size == 1) {
                            val p = seg[0]
                            val pt = Offset(xForTime(p.timeMs), yForScore(p.score))
                            val isLastSeg = segIdx == segments.lastIndex
                            if (isLastSeg && isLiveActive) {
                                val startX = (pt.x - 16.dp.toPx()).coerceAtLeast(stripLeft)
                                if (pt.x - startX >= 2.dp.toPx()) {
                                    stubAreaPath.reset()
                                    stubAreaPath.moveTo(startX, padTop + plotH)
                                    stubAreaPath.lineTo(startX, pt.y)
                                    stubAreaPath.lineTo(pt.x, pt.y)
                                    stubAreaPath.lineTo(pt.x, padTop + plotH)
                                    stubAreaPath.close()
                                    drawPath(path = stubAreaPath, brush = areaBrush)
                                    drawLine(
                                        brush = verticalBrush,
                                        start = Offset(startX, pt.y),
                                        end = pt,
                                        strokeWidth = 3.2.dp.toPx(),
                                        cap = StrokeCap.Round
                                    )
                                } else {
                                    val color = StressMapper.getStressTier(p.score.roundToInt().coerceIn(0, 100)).color
                                    drawCircle(color = color, radius = 3.5.dp.toPx(), center = pt)
                                }
                            } else {
                                val color = StressMapper.getStressTier(p.score.roundToInt().coerceIn(0, 100)).color
                                drawCircle(color = color, radius = 3.5.dp.toPx(), center = pt)
                            }
                        } else {
                            strokePath.reset()
                            areaPath.reset()

                            val firstX = xForTime(seg[0].timeMs)
                            val firstY = yForScore(seg[0].score)
                            strokePath.moveTo(firstX, firstY)
                            areaPath.moveTo(firstX, padTop + plotH)
                            areaPath.lineTo(firstX, firstY)

                            val n = seg.size
                            for (i in 0 until n - 1) {
                                val p0 = if (i > 0) seg[i - 1] else seg[i]
                                val p1 = seg[i]
                                val p2 = seg[i + 1]
                                val p3 = if (i + 2 < n) seg[i + 2] else seg[i + 1]

                                val p0x = xForTime(p0.timeMs)
                                val p0y = yForScore(p0.score)
                                val p1x = xForTime(p1.timeMs)
                                val p1y = yForScore(p1.score)
                                val p2x = xForTime(p2.timeMs)
                                val p2y = yForScore(p2.score)
                                val p3x = xForTime(p3.timeMs)
                                val p3y = yForScore(p3.score)

                                val currX = maxOf(p1x, p2x)
                                val c1x = (p1x + (p2x - p0x) / 6f).coerceIn(p1x, currX)
                                val c2x = (p2x - (p3x - p1x) / 6f).coerceIn(c1x, currX)

                                // Clamp control Y within segment endpoints so bridged spans stay smooth without overshoot
                                val minSegY = minOf(p1y, p2y).coerceAtLeast(padTop)
                                val maxSegY = maxOf(p1y, p2y).coerceAtMost(padTop + plotH)
                                val c1y = (p1y + (p2y - p0y) / 6f).coerceIn(minSegY, maxSegY)
                                val c2y = (p2y - (p3y - p1y) / 6f).coerceIn(minSegY, maxSegY)

                                strokePath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)
                                areaPath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)
                            }

                            val lastX = xForTime(seg[n - 1].timeMs)
                            areaPath.lineTo(lastX, padTop + plotH)
                            areaPath.close()

                            drawPath(path = areaPath, brush = areaBrush)
                            drawPath(path = strokePath, brush = verticalBrush, style = lineStroke)
                        }
                    }
                }
            }

            // Fallback baseline if prepared data has no valid segments and no active gap
            if (data != null && segments.isEmpty() && gaps.isEmpty()) {
                drawLine(
                    color = Color(0xFFFCC01E).copy(alpha = 0.35f),
                    start = Offset(padLeft, yForScore(50f)),
                    end = Offset(padLeft + plotW, yForScore(50f)),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = dashEffect
                )
            }

            // 4. Glowing Dot Indicator at the end of the plotted curve (never inside an actual gap)
            val lastPoint = segments.lastOrNull()?.lastOrNull()
            if (lastPoint != null) {
                val lastPlottedOffset = Offset(xForTime(lastPoint.timeMs), yForScore(lastPoint.score))
                val insideExactGap = gaps.any {
                    lastPoint.timeMs > it.startMs && lastPoint.timeMs < it.endMs
                }
                val isAtLiveEdge = isLiveActive && (windowEndMs - lastPoint.timeMs) <= 60_000L
                if (!insideExactGap || isAtLiveEdge) {
                    val plottedScore = lastPoint.score.roundToInt().coerceIn(0, 100)
                    val tier = StressMapper.getStressTier(plottedScore)

                    if (isAtLiveEdge) {
                        drawCircle(
                            color = tier.color.copy(alpha = 0.24f),
                            radius = 11.dp.toPx(),
                            center = lastPlottedOffset
                        )
                        drawCircle(
                            color = tier.color.copy(alpha = 0.48f),
                            radius = 7.dp.toPx(),
                            center = lastPlottedOffset
                        )
                        drawCircle(
                            color = tier.color,
                            radius = 4.2.dp.toPx(),
                            center = lastPlottedOffset
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 1.8.dp.toPx(),
                            center = lastPlottedOffset
                        )
                    } else {
                        drawCircle(
                            color = tier.color.copy(alpha = 0.85f),
                            radius = 3.5.dp.toPx(),
                            center = lastPlottedOffset
                        )
                    }
                }
            }

            // 5. X-Axis Time Labels (using pre-measured layouts)
            val minPaddingPx = 14.dp.toPx()
            var lastDrawnRight = -Float.MAX_VALUE
            val lastTick = axisTickLayouts[3]
            val label3Left = padLeft + plotW - lastTick.textW
            val tickY = padTop + plotH + 8.dp.toPx()

            for (info in axisTickLayouts) {
                val tickX = padLeft + (plotW * info.index / 3f)
                val xOffset = when (info.index) {
                    0 -> padLeft
                    3 -> label3Left
                    else -> tickX - info.textW / 2f
                }
                val left = xOffset
                val right = xOffset + info.textW
                val shouldDraw = when (info.index) {
                    0 -> true
                    3 -> left >= lastDrawnRight + minPaddingPx
                    else -> left >= lastDrawnRight + minPaddingPx && right <= label3Left - minPaddingPx
                }
                if (shouldDraw) {
                    drawText(
                        textLayoutResult = info.layout,
                        topLeft = Offset(x = xOffset, y = tickY)
                    )
                    lastDrawnRight = right
                }
            }
        }

        // 6. Interactive Scrubbing & Tap Callout Overlay Canvas
        Canvas(modifier = pointerModifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val padLeft = 8.dp.toPx()
            val padRight = 108.dp.toPx()
            val padTop = 24.dp.toPx()
            val padBottom = 26.dp.toPx()

            val plotW = (w - padLeft - padRight).coerceAtLeast(1f)
            val plotH = (h - padTop - padBottom).coerceAtLeast(1f)
            val windowSpan = (windowEndMs - windowStartMs).coerceAtLeast(1L).toFloat()

            fun xForTime(tMs: Long): Float {
                val progress = ((tMs - windowStartMs).toFloat() / windowSpan).coerceIn(0f, 1f)
                return padLeft + progress * plotW
            }

            fun timeForX(x: Float): Long {
                val progress = ((x - padLeft) / plotW).coerceIn(0f, 1f)
                return windowStartMs + (progress * windowSpan).toLong()
            }

            fun yForScore(score: Float): Float {
                val norm = (score / 100f).coerceIn(0f, 1f)
                return padTop + plotH * (1f - norm)
            }

            val data = preparedData
            val gaps = data?.gaps ?: emptyList()

            touchXState.value?.let { curX ->
                if (curX in padLeft..(padLeft + plotW)) {
                    val resolvedBands = resolveVisualStressBands(
                        gaps = gaps,
                        windowStartMs = windowStartMs,
                        windowEndMs = windowEndMs,
                        padLeft = padLeft,
                        plotW = plotW,
                        minBandW = 10.dp.toPx(),
                        isLiveActive = isWatchOnWrist && !isCharging,
                        liveRightMarginPx = 5.dp.toPx(),
                        xForTime = ::xForTime
                    )

                    val targetTimeMs = timeForX(curX)
                    val hitGap = resolvedBands.firstOrNull { curX in it.xStart..it.xEnd }?.gap
                        ?: gaps.firstOrNull { targetTimeMs in it.startMs..it.endMs }

                    var scrubberX = curX
                    var scrubDotOffset: Offset? = null
                    var scrubDotColor: Color? = null

                    val tooltip = if (hitGap != null) {
                        val (gapReasonStr, gapColor) = when (hitGap.kind) {
                            StressGapKind.CHARGING -> "Watch Charging" to ChargingIconColor
                            StressGapKind.OFF_WRIST -> "Watch Off-Wrist" to OffWristAccent
                            StressGapKind.NO_DATA -> "No Data" to NoDataAccent
                            StressGapKind.CALIBRATING -> "HRV Calibrating" to CalibratingAccent
                        }
                        val durationMin = ((hitGap.endMs - hitGap.startMs) / 60_000L).toInt().coerceAtLeast(1)
                        val timeSpan = "${tooltipTimeFormat.format(Date(hitGap.startMs))} - ${tooltipTimeFormat.format(Date(hitGap.endMs))} (${durationMin}m)"
                        StressTooltipData(
                            title = gapReasonStr,
                            detail = timeSpan,
                            color = gapColor
                        )
                    } else {
                        val sortedValid = data?.validSortedPoints ?: emptyList()
                        val closest = findClosestStressPoint(sortedValid, targetTimeMs)
                        if (closest != null && abs(closest.timestampMs - targetTimeMs) <= gapLimitMs) {
                            val tier = StressMapper.getStressTier(closest.stressScore)
                            val title = "Stress ${closest.stressScore} (${tier.label})"
                            val detail = "HRV ${closest.rmssdMs} ms • ${tooltipTimeFormat.format(Date(closest.timestampMs))}"
                            val ptX = xForTime(closest.timestampMs)
                            val curveScore = sampleStressScoreAtTime(data?.segments ?: emptyList(), closest.timestampMs)
                                ?: closest.stressScore.toFloat()
                            scrubberX = ptX
                            scrubDotOffset = Offset(ptX, yForScore(curveScore))
                            scrubDotColor = tier.color
                            StressTooltipData(title, detail, tier.color)
                        } else {
                            StressTooltipData(
                                title = "No Reading",
                                detail = tooltipTimeFormat.format(Date(targetTimeMs)),
                                color = MutedGrey
                            )
                        }
                    }

                    // 1. Vertical white scrub line (matches Blood Glucose chart)
                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = Offset(scrubberX, padTop),
                        end = Offset(scrubberX, padTop + plotH),
                        strokeWidth = 1.5.dp.toPx()
                    )

                    // 2. Highlighted point marker on curve (outer white halo + inner active segment color)
                    if (scrubDotOffset != null && scrubDotColor != null) {
                        drawCircle(color = Color.White, radius = 6.dp.toPx(), center = scrubDotOffset)
                        drawCircle(color = scrubDotColor, radius = 4.dp.toPx(), center = scrubDotOffset)
                    }

                    val titleLayout = textMeasurer.measure(
                        text = tooltip.title,
                        style = TextStyle(
                            color = tooltip.color,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    )
                    val detailLayout = textMeasurer.measure(
                        text = tooltip.detail,
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center
                        )
                    )

                    val boxW = maxOf(titleLayout.size.width, detailLayout.size.width) + 16.dp.toPx()
                    val boxH = 34.dp.toPx()
                    val boxX = (scrubberX - boxW / 2f).coerceIn(padLeft, (padLeft + plotW - boxW).coerceAtLeast(padLeft))
                    val boxY = padTop + 2.dp.toPx()

                    drawRoundRect(
                        color = Color(0xFF1E1E24),
                        topLeft = Offset(boxX, boxY),
                        size = Size(boxW, boxH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                    )
                    drawRoundRect(
                        color = tooltip.color.copy(alpha = 0.6f),
                        topLeft = Offset(boxX, boxY),
                        size = Size(boxW, boxH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                        style = Stroke(width = 1.dp.toPx())
                    )
                    drawText(
                        textLayoutResult = titleLayout,
                        topLeft = Offset(boxX + (boxW - titleLayout.size.width) / 2f, boxY + 3.dp.toPx())
                    )
                    drawText(
                        textLayoutResult = detailLayout,
                        topLeft = Offset(boxX + (boxW - detailLayout.size.width) / 2f, boxY + 17.dp.toPx())
                    )
                }
            }
        }
    }
}