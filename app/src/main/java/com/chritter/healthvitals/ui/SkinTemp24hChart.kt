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

@Immutable
internal data class TempGapBand(
    val startMs: Long,
    val endMs: Long,
    val reason: VitalsGapReason
)

@Immutable
private data class VisualTempBand(
    val gap: TempGapBand,
    val xStart: Float,
    val xEnd: Float
)

@Immutable
internal data class TempPlotPoint(
    val timeMs: Long,
    val tempF: Float
)

@Immutable
internal data class PreparedSkinTempChartData(
    val gaps: List<TempGapBand>,
    val segments: List<List<TempPlotPoint>>,
    val scrubSortedPoints: List<TimestampedTempPoint>,
    val lastPoint: TempPlotPoint?,
    val hasValidData: Boolean,
    val baseline: Float,
    val rangeDelta: Float
)

@Immutable
private data class TempGapStyle(
    val bandBg: Color,
    val borderColor: Color,
    val badgeBg: Color,
    val badgeBorder: Color,
    val iconColor: Color
)

@Immutable
private data class TempTooltipData(
    val title: String,
    val detail: String,
    val color: Color
)

@Immutable
private data class TempYAxisLabelLayout(
    val tempVal: Float,
    val layout: TextLayoutResult
)

@Immutable
private data class TempAxisTickLayout(
    val layout: TextLayoutResult,
    val textW: Float,
    val index: Int
)

private val TempChargingIconColor = Color(0xFFFBBF24)
private val TempOffWristAccent = Color(0xFF94A3B8)
private val TempGridColor = Color(0xFF2C2C2E)
private val TempBaselineColor = Color(0xFFFF9500)
private val TempCoolColor = Color(0xFF38BDF8)
private val TempMutedGrey = Color(0xFF8E8E93)

private val TempChargingGapStyle = TempGapStyle(
    bandBg = Color(0x2AF59E0B),
    borderColor = Color(0x88F59E0B),
    badgeBg = Color(0x33F59E0B),
    badgeBorder = Color(0x90F59E0B),
    iconColor = TempChargingIconColor
)

private val TempOffWristGapStyle = TempGapStyle(
    bandBg = Color(0x2064748B),
    borderColor = Color(0x7594A3B8),
    badgeBg = Color(0x2E64748B),
    badgeBorder = Color(0x8094A3B8),
    iconColor = Color(0xFFCBD5E1)
)

private val TempNoDataAccent = Color(0xFF71717A)

private val TempNoDataGapStyle = TempGapStyle(
    bandBg = Color(0x1652525B),
    borderColor = Color(0x5571717A),
    badgeBg = Color(0x2452525B),
    badgeBorder = Color(0x6671717A),
    iconColor = Color(0xFFA1A1AA)
)

private fun mergeAndNormalizeTempGaps(rawGaps: List<TempGapBand>): List<TempGapBand> {
    if (rawGaps.isEmpty()) return emptyList()

    fun mergeSameReason(list: List<TempGapBand>): List<TempGapBand> {
        if (list.isEmpty()) return emptyList()
        val sorted = list.sortedBy { it.startMs }
        val merged = ArrayList<TempGapBand>(sorted.size)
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

    val charging = mergeSameReason(rawGaps.filter { it.reason == VitalsGapReason.CHARGING })
        .toMutableList()
    val rawOffWrist = mergeSameReason(rawGaps.filter { it.reason == VitalsGapReason.OFF_WRIST })

    // Subtract charging windows from off-wrist windows so bands never overlap
    val trimmedOffWrist = ArrayList<TempGapBand>()
    for (off in rawOffWrist) {
        var pieces = listOf(off.startMs to off.endMs)
        for (chg in charging) {
            val nextPieces = ArrayList<Pair<Long, Long>>()
            for ((s, e) in pieces) {
                if (chg.endMs <= s || chg.startMs >= e) {
                    nextPieces.add(s to e)
                } else {
                    if (chg.startMs > s) nextPieces.add(s to chg.startMs)
                    if (chg.endMs < e) nextPieces.add(chg.endMs to e)
                }
            }
            pieces = nextPieces
        }
        for ((s, e) in pieces) {
            if (e > s) trimmedOffWrist.add(TempGapBand(s, e, VitalsGapReason.OFF_WRIST))
        }
    }

    // Absorb brief off-wrist transition slivers (<= 3 min) touching a charging band into charging
    val sliverThresholdMs = 3 * 60 * 1000L
    val touchToleranceMs = 60_000L
    val keptOffWrist = ArrayList<TempGapBand>()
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
    val explicitGaps = ArrayList<TempGapBand>(finalCharging.size + keptOffWrist.size).apply {
        addAll(finalCharging)
        addAll(keptOffWrist)
    }

    val rawNoData = mergeSameReason(rawGaps.filter { it.reason == VitalsGapReason.NO_DATA })
    val keptNoData = ArrayList<TempGapBand>()
    for (nd in rawNoData) {
        var pieces = listOf(nd.startMs to nd.endMs)
        for (ex in explicitGaps) {
            val nextPieces = ArrayList<Pair<Long, Long>>()
            for ((s, e) in pieces) {
                if (ex.endMs <= s || ex.startMs >= e) {
                    nextPieces.add(s to e)
                } else {
                    if (ex.startMs > s) nextPieces.add(s to ex.startMs)
                    if (ex.endMs < e) nextPieces.add(ex.endMs to e)
                }
            }
            pieces = nextPieces
        }
        for ((s, e) in pieces) {
            if (e > s) keptNoData.add(TempGapBand(s, e, VitalsGapReason.NO_DATA))
        }
    }

    val combined = ArrayList<TempGapBand>(explicitGaps.size + keptNoData.size)
    combined.addAll(explicitGaps)
    combined.addAll(keptNoData)
    combined.sortBy { it.startMs }
    return combined
}

private fun resolveVisualTempBands(
    gaps: List<TempGapBand>,
    windowStartMs: Long,
    windowEndMs: Long,
    padLeft: Float,
    plotW: Float,
    minBandW: Float,
    isLiveActive: Boolean,
    liveRightMarginPx: Float,
    xForTime: (Long) -> Float
): List<VisualTempBand> {
    if (gaps.isEmpty()) return emptyList()
    val rightEdge = padLeft + plotW
    val maxHistoricalRight = if (isLiveActive) {
        (rightEdge - liveRightMarginPx).coerceAtLeast(padLeft + minBandW)
    } else {
        rightEdge
    }

    val resolved = ArrayList<VisualTempBand>(gaps.size)
    for (gap in gaps) {
        val rawStart = xForTime(gap.startMs).coerceIn(padLeft, rightEdge)
        val rawEnd = xForTime(gap.endMs).coerceIn(rawStart, rightEdge)
        val isLiveTail = !isLiveActive && gap.endMs >= windowEndMs - 60_000L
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
                if (prev.gap.reason == gap.reason) {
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
            resolved.add(VisualTempBand(gap = gap, xStart = xStart, xEnd = xEnd))
        }
    }
    return resolved
}

private fun isInsideExplicitTempGap(tMs: Long, gaps: List<TempGapBand>): Boolean {
    for (i in gaps.indices) {
        val g = gaps[i]
        if (tMs >= g.startMs && tMs <= g.endMs) return true
    }
    return false
}

private fun crossesExplicitTempGap(t1: Long, t2: Long, gaps: List<TempGapBand>): Boolean {
    val lo = minOf(t1, t2)
    val hi = maxOf(t1, t2)
    for (i in gaps.indices) {
        val g = gaps[i]
        if (g.endMs > lo && g.startMs < hi) return true
    }
    return false
}

private fun findClosestTempPoint(
    sortedPoints: List<TimestampedTempPoint>,
    targetMs: Long
): TimestampedTempPoint? {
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

private fun deduplicateAndSortTempPoints(points: List<TimestampedTempPoint>): List<TimestampedTempPoint> {
    if (points.isEmpty()) return emptyList()
    val sorted = points.sortedBy { it.timestampMs }
    val result = ArrayList<TimestampedTempPoint>(sorted.size)

    var idx = 0
    while (idx < sorted.size) {
        val sec = sorted[idx].timestampMs / 1000L
        var end = idx + 1
        while (end < sorted.size && (sorted[end].timestampMs / 1000L) == sec) {
            end++
        }

        val mergedPt = if (end - idx == 1) {
            sorted[idx]
        } else {
            var tempSum = 0.0
            var timeSum = 0L
            var anyCharging = false
            var allOnWrist = true
            for (k in idx until end) {
                val p = sorted[k]
                tempSum += p.tempF.toDouble()
                timeSum += p.timestampMs
                if (p.isCharging) anyCharging = true
                if (!p.isOnWrist) allOnWrist = false
            }
            val count = end - idx
            TimestampedTempPoint(
                timestampMs = timeSum / count,
                tempF = (tempSum / count).toFloat(),
                isCharging = anyCharging,
                isOnWrist = allOnWrist
            )
        }

        if (result.isEmpty() || mergedPt.timestampMs > result[result.lastIndex].timestampMs) {
            result.add(mergedPt)
        }
        idx = end
    }
    return result
}

private fun sampleTempAtTime(
    segments: List<List<TempPlotPoint>>,
    targetMs: Long
): Float? {
    for (seg in segments) {
        if (seg.isEmpty()) continue
        if (targetMs < seg.first().timeMs || targetMs > seg.last().timeMs) continue
        if (seg.size == 1) return seg[0].tempF
        var low = 0
        var high = seg.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTime = seg[mid].timeMs
            when {
                midTime < targetMs -> low = mid + 1
                midTime > targetMs -> high = mid - 1
                else -> return seg[mid].tempF
            }
        }
        val p1 = seg[high.coerceIn(0, seg.lastIndex)]
        val p2 = seg[low.coerceIn(0, seg.lastIndex)]
        val span = (p2.timeMs - p1.timeMs).coerceAtLeast(1L).toFloat()
        val frac = ((targetMs - p1.timeMs).toFloat() / span).coerceIn(0f, 1f)
        return p1.tempF + (p2.tempF - p1.tempF) * frac
    }
    return null
}

internal fun prepareSkinTempChartData(
    timestampedPoints: List<TimestampedTempPoint>,
    timestampedStressPoints: List<TimestampedStressPoint>,
    isWatchOnWrist: Boolean,
    isCharging: Boolean,
    history: List<Float>,
    currentTemp: Float,
    baselineTemp: Float,
    windowStartMs: Long,
    windowEndMs: Long,
    timelineHours: Int,
    lastWristOnTimeMs: Long,
    gapLimitMs: Long,
    statusIntervals: List<DeviceStatusInterval>
): PreparedSkinTempChartData {
    // 1. Filter valid temperature points (82°F..102°F) within window, excluding off-wrist, charging & warmup
    val inWindowTimestamped = ArrayList<TimestampedTempPoint>()
    var lastValidTempMs: Long? = null
    for (pt in timestampedPoints) {
        val ts = pt.timestampMs
        if (ts in windowStartMs..windowEndMs) {
            inWindowTimestamped.add(pt)
            if (pt.isOnWrist && !pt.isCharging && (lastValidTempMs == null || ts > lastValidTempMs)) {
                lastValidTempMs = ts
            }
        }
    }

    val pointsToProcess = if (inWindowTimestamped.isNotEmpty()) {
        inWindowTimestamped
    } else {
        val rawList = history.filter { it in 82f..102f }
            .ifEmpty { if (currentTemp in 82f..102f) listOf(currentTemp) else emptyList() }
        when {
            rawList.isEmpty() -> emptyList()
            rawList.size == 1 -> listOf(
                TimestampedTempPoint(windowEndMs, rawList[0], isCharging = isCharging, isOnWrist = isWatchOnWrist)
            )
            else -> {
                val intervalMs = (windowEndMs - windowStartMs) / (rawList.size - 1)
                rawList.mapIndexed { index, temp ->
                    TimestampedTempPoint(windowStartMs + index * intervalMs, temp)
                }
            }
        }
    }

    val wristOnWarmupThresholdMs = 3 * 60 * 1000L
    val validFiltered = ArrayList<TimestampedTempPoint>(pointsToProcess.size)
    for (pt in pointsToProcess) {
        val validRange = pt.tempF in 82f..102f
        val onWrist = pt.isOnWrist && !pt.isCharging
        val notInWristOnWarmup = if (lastWristOnTimeMs > 0L) {
            pt.timestampMs < lastWristOnTimeMs || pt.timestampMs > (lastWristOnTimeMs + wristOnWarmupThresholdMs)
        } else {
            true
        }
        if (validRange && onWrist && notInWristOnWarmup) {
            validFiltered.add(pt)
        }
    }
    val rawFilteredPoints = deduplicateAndSortTempPoints(validFiltered)

    // 2. Unified Gaps (Off-Wrist vs Charging) + live-state safeguard
    val unified = calculateUnifiedChartGaps(
        stressPoints = timestampedStressPoints,
        tempPoints = timestampedPoints,
        isWatchOnWrist = isWatchOnWrist,
        isCharging = isCharging,
        windowStartMs = windowStartMs,
        windowEndMs = windowEndMs,
        gapLimitMs = gapLimitMs,
        statusIntervals = statusIntervals
    ).mapNotNull { g ->
        val s = g.startMs.coerceIn(windowStartMs, windowEndMs)
        val e = g.endMs.coerceIn(windowStartMs, windowEndMs)
        if (e > s) TempGapBand(s, e, g.reason) else null
    }.toMutableList()

    if (isCharging || !isWatchOnWrist) {
        val liveReason = if (isCharging) VitalsGapReason.CHARGING else VitalsGapReason.OFF_WRIST
        val hasLiveTail = unified.any { it.endMs >= windowEndMs - 60_000L && it.reason == liveReason }
        if (!hasLiveTail) {
            var lastValidStressMs: Long? = null
            for (sp in timestampedStressPoints) {
                val ts = sp.timestampMs
                if (ts in windowStartMs..windowEndMs && sp.isOnWrist && !sp.isCharging) {
                    if (lastValidStressMs == null || ts > lastValidStressMs) {
                        lastValidStressMs = ts
                    }
                }
            }
            val lastGapEndMs = unified.maxOfOrNull { it.endMs }
            val anchorStart = listOfNotNull(lastValidTempMs, lastValidStressMs, lastGapEndMs)
                .maxOrNull()
                ?: (windowEndMs - 60_000L)
            val safeStart = anchorStart.coerceIn(
                windowStartMs,
                (windowEndMs - 1_000L).coerceAtLeast(windowStartMs)
            )
            if (windowEndMs > safeStart) {
                unified.add(TempGapBand(safeStart, windowEndMs, liveReason))
            }
        }
    }

    val gaps = mergeAndNormalizeTempGaps(unified)

    // 3. Single-pass O(N) bucket aggregation (never averaging across explicit gaps)
    val bucketMinutes = if (timelineHours <= 6) 3 else 10
    val bucketDurationMs = bucketMinutes * 60 * 1000L
    val bucketsCount = ((timelineHours * 60) / bucketMinutes).coerceAtLeast(1)

    val bucketsWithData = ArrayList<TimestampedTempPoint>()
    var curBucketIdx = -1
    var curTempSum = 0.0
    var curTimeSum = 0L
    var curCount = 0
    var lastAddedTime = Long.MIN_VALUE

    fun flushBucket() {
        if (curCount > 0) {
            val avgTemp = (curTempSum / curCount).toFloat()
            val avgTime = curTimeSum / curCount
            if (!isInsideExplicitTempGap(avgTime, gaps)) {
                bucketsWithData.add(
                    TimestampedTempPoint(avgTime, avgTemp, isCharging = false, isOnWrist = true)
                )
            }
            curTempSum = 0.0
            curTimeSum = 0L
            curCount = 0
        }
    }

    for (pt in rawFilteredPoints) {
        val ts = pt.timestampMs
        if (isInsideExplicitTempGap(ts, gaps)) continue
        val bIdx = ((ts - windowStartMs) / bucketDurationMs).toInt().coerceIn(0, bucketsCount - 1)
        val crossedGap = curCount > 0 && crossesExplicitTempGap(lastAddedTime, ts, gaps)
        if (bIdx != curBucketIdx || crossedGap) {
            flushBucket()
            curBucketIdx = bIdx
        }
        curTempSum += pt.tempF.toDouble()
        curTimeSum += ts
        curCount++
        lastAddedTime = ts
    }
    flushBucket()

    // 4. 5-point rolling moving average constrained to nearby readings without bleeding across gaps
    val smoothedPoints = List(bucketsWithData.size) { idx ->
        val pt = bucketsWithData[idx]
        var sum = pt.tempF
        var count = 1
        var prevTime = pt.timestampMs
        for (step in 1..2) {
            val targetIdx = idx - step
            if (targetIdx < 0) break
            val candidate = bucketsWithData[targetIdx]
            if (prevTime - candidate.timestampMs > gapLimitMs ||
                crossesExplicitTempGap(candidate.timestampMs, prevTime, gaps)
            ) {
                break
            }
            sum += candidate.tempF
            count++
            prevTime = candidate.timestampMs
        }
        var nextTime = pt.timestampMs
        for (step in 1..2) {
            val targetIdx = idx + step
            if (targetIdx >= bucketsWithData.size) break
            val candidate = bucketsWithData[targetIdx]
            if (candidate.timestampMs - nextTime > gapLimitMs ||
                crossesExplicitTempGap(nextTime, candidate.timestampMs, gaps)
            ) {
                break
            }
            sum += candidate.tempF
            count++
            nextTime = candidate.timestampMs
        }
        pt.copy(tempF = sum / count)
    }

    // 5. Build continuous segments: break ONLY across explicit gaps; linearly interpolate sparse on-wrist spans
    val segments = ArrayList<MutableList<TempPlotPoint>>()
    var currSeg: MutableList<TempPlotPoint>? = null
    var lastRealPt: TimestampedTempPoint? = null

    for (pt in smoothedPoints) {
        if (isInsideExplicitTempGap(pt.timestampMs, gaps)) {
            currSeg = null
            lastRealPt = null
            continue
        }
        val prev = lastRealPt
        if (currSeg == null || prev == null || crossesExplicitTempGap(prev.timestampMs, pt.timestampMs, gaps)) {
            currSeg = ArrayList<TempPlotPoint>().apply {
                add(TempPlotPoint(pt.timestampMs, pt.tempF))
            }
            segments.add(currSeg)
        } else {
            val spanMs = pt.timestampMs - prev.timestampMs
            if (spanMs > bucketDurationMs * 2L) {
                var midTime = prev.timestampMs + bucketDurationMs
                while (midTime < pt.timestampMs - bucketDurationMs / 2L) {
                    if (!isInsideExplicitTempGap(midTime, gaps)) {
                        val frac = (midTime - prev.timestampMs).toFloat() / spanMs.toFloat()
                        val interpTemp = prev.tempF + (pt.tempF - prev.tempF) * frac
                        currSeg.add(TempPlotPoint(midTime, interpTemp))
                    }
                    midTime += bucketDurationMs
                }
            }
            currSeg.add(TempPlotPoint(pt.timestampMs, pt.tempF))
        }
        lastRealPt = pt
    }

    val validBaselineTemp = if (baselineTemp in 82f..102f) baselineTemp else 0f
    val validCurrentTemp = if (currentTemp in 82f..102f) currentTemp else 0f

    // 6. Anchor live on-wrist tip cleanly to windowEndMs so Skin Temp's dot aligns with Live Stress
    val scrubPoints = ArrayList<TimestampedTempPoint>(smoothedPoints.size + 1)
    scrubPoints.addAll(smoothedPoints)

    if (isWatchOnWrist && !isCharging && !isInsideExplicitTempGap(windowEndMs, gaps)) {
        val liveTemp = when {
            validCurrentTemp > 0f -> validCurrentTemp
            smoothedPoints.isNotEmpty() -> smoothedPoints.last().tempF
            else -> 0f
        }
        if (liveTemp > 0f) {
            val lastSeg = segments.lastOrNull()
            val lastSegPt = lastSeg?.lastOrNull()
            if (lastSeg != null && lastSegPt != null && !crossesExplicitTempGap(lastSegPt.timeMs, windowEndMs, gaps)) {
                if (windowEndMs > lastSegPt.timeMs + 1_000L) {
                    lastSeg.add(TempPlotPoint(windowEndMs, liveTemp))
                }
            } else {
                // Watch recently came back on wrist after a gap (or first live point): start clean post-gap tip
                segments.add(mutableListOf(TempPlotPoint(windowEndMs, liveTemp)))
            }
            val lastScrubMs = scrubPoints.lastOrNull()?.timestampMs ?: Long.MIN_VALUE
            if (windowEndMs > lastScrubMs) {
                scrubPoints.add(
                    TimestampedTempPoint(
                        timestampMs = windowEndMs,
                        tempF = liveTemp,
                        isCharging = false,
                        isOnWrist = true
                    )
                )
            }
        }
    }

    // 7. Anchor segment endpoints flush to adjacent gap boundaries (unless separated by a true dropout)
    val anchorWindowMs = maxOf(gapLimitMs, 60 * 60_000L)
    for (gap in gaps) {
        val prevSeg = segments.lastOrNull { it.isNotEmpty() && it.last().timeMs < gap.startMs }
        if (prevSeg != null) {
            val lastPt = prevSeg.last()
            if (gap.startMs - lastPt.timeMs in 1L..anchorWindowMs &&
                !crossesExplicitTempGap(lastPt.timeMs, gap.startMs, gaps)
            ) {
                prevSeg.add(TempPlotPoint(gap.startMs, lastPt.tempF))
            }
        }

        val nextSeg = segments.firstOrNull { it.isNotEmpty() && it.first().timeMs > gap.endMs }
        if (nextSeg != null) {
            val firstPt = nextSeg.first()
            if (firstPt.timeMs - gap.endMs in 1L..anchorWindowMs &&
                !crossesExplicitTempGap(gap.endMs, firstPt.timeMs, gaps)
            ) {
                nextSeg.add(0, TempPlotPoint(gap.endMs, firstPt.tempF))
            }
        }
    }

    val hasValidData = validCurrentTemp > 0f || validBaselineTemp > 0f || smoothedPoints.isNotEmpty()
    val baseline = when {
        !hasValidData -> 0f
        validBaselineTemp > 0f -> validBaselineTemp
        validCurrentTemp > 0f -> validCurrentTemp
        else -> smoothedPoints.firstOrNull()?.tempF ?: 0f
    }

    val rangeDelta = if (!hasValidData) {
        0.5f
    } else {
        var maxDev = 0f
        for (pt in smoothedPoints) {
            val dev = abs(pt.tempF - baseline)
            if (dev > maxDev) maxDev = dev
        }
        if (validCurrentTemp > 0f && isWatchOnWrist && !isCharging) {
            val curDev = abs(validCurrentTemp - baseline)
            if (curDev > maxDev) maxDev = curDev
        }
        val rawDelta = maxOf(0.5f, if (maxDev > 0f) maxDev * 1.2f else 0.5f)
        (rawDelta * 10f).roundToInt() / 10f
    }

    return PreparedSkinTempChartData(
        gaps = gaps,
        segments = segments,
        scrubSortedPoints = scrubPoints,
        lastPoint = segments.lastOrNull()?.lastOrNull(),
        hasValidData = hasValidData,
        baseline = baseline,
        rangeDelta = rangeDelta
    )
}

private fun DrawScope.drawTempChargingBoltIcon(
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

private fun DrawScope.drawTempOffWristWatchIcon(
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
fun SkinTemp24hChart(
    timestampedPoints: List<TimestampedTempPoint> = emptyList(),
    timestampedStressPoints: List<TimestampedStressPoint> = emptyList(),
    isWatchOnWrist: Boolean = true,
    isCharging: Boolean = false,
    history: List<Float> = emptyList(),
    currentTemp: Float = 0f,
    baselineTemp: Float = 0f,
    timelineHours: Int = 6,
    lastWristOnTimeMs: Long = 0L,
    statusIntervals: List<DeviceStatusInterval> = emptyList(),
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()

    // Read only in pointerInput and Canvas draw phase (never triggers recomposition during scrub)
    val touchXState = remember { mutableStateOf<Float?>(null) }

    val latestDataMs = remember(timestampedPoints, timestampedStressPoints) {
        maxOf(
            timestampedPoints.maxOfOrNull { it.timestampMs } ?: 0L,
            timestampedStressPoints.maxOfOrNull { it.timestampMs } ?: 0L
        )
    }

    // Exact same remember keys as LiveStress24hChart so both X-axes stay locked together
    val nowMs = remember(latestDataMs, timelineHours) {
        maxOf(System.currentTimeMillis(), latestDataMs)
    }

    val windowStartMs = remember(nowMs, timelineHours) {
        nowMs - timelineHours * 3600 * 1000L
    }
    val windowEndMs = nowMs

    // Matches LiveStress24hChart exactly so both charts always agree on gap bands
    val gapLimitMs = remember(timelineHours) {
        if (timelineHours <= 6) 15 * 60 * 1000L else 30 * 60 * 1000L
    }

    // Heavy filtering, deduplication, gap calculation, smoothing, and interpolation run off the main thread
    var preparedData by remember { mutableStateOf<PreparedSkinTempChartData?>(null) }
    LaunchedEffect(
        timestampedPoints,
        timestampedStressPoints,
        isWatchOnWrist,
        isCharging,
        history,
        currentTemp,
        baselineTemp,
        windowStartMs,
        windowEndMs,
        timelineHours,
        lastWristOnTimeMs,
        gapLimitMs,
        statusIntervals
    ) {
        preparedData = withContext(Dispatchers.Default) {
            prepareSkinTempChartData(
                timestampedPoints = timestampedPoints,
                timestampedStressPoints = timestampedStressPoints,
                isWatchOnWrist = isWatchOnWrist,
                isCharging = isCharging,
                history = history,
                currentTemp = currentTemp,
                baselineTemp = baselineTemp,
                windowStartMs = windowStartMs,
                windowEndMs = windowEndMs,
                timelineHours = timelineHours,
                lastWristOnTimeMs = lastWristOnTimeMs,
                gapLimitMs = gapLimitMs,
                statusIntervals = statusIntervals
            )
        }
    }

    val validFallbackBaseline = if (baselineTemp in 82f..102f) baselineTemp else if (currentTemp in 82f..102f) currentTemp else 0f
    val hasValidData = preparedData?.hasValidData ?: (validFallbackBaseline > 0f)
    val baseline = preparedData?.baseline ?: validFallbackBaseline
    val rangeDelta = preparedData?.rangeDelta ?: 0.5f

    // Pre-measure right-aligned Y-axis labels only when baseline or range changes
    val yAxisLabelLayouts = remember(hasValidData, baseline, rangeDelta, textMeasurer) {
        val formattedBaselineStr = if (hasValidData) String.format(Locale.US, "%.1f°F", baseline) else ""
        val baselineLabel = if (hasValidData) "Baseline ($formattedBaselineStr)" else "Baseline"
        listOf(
            Triple(String.format(Locale.US, "+%.1f°F", rangeDelta), baseline + rangeDelta, false),
            Triple(baselineLabel, baseline, true),
            Triple(String.format(Locale.US, "-%.1f°F", rangeDelta), baseline - rangeDelta, false)
        ).map { (labelText, tempVal, isBaseline) ->
            TempYAxisLabelLayout(
                tempVal = tempVal,
                layout = textMeasurer.measure(
                    text = labelText,
                    style = TextStyle(
                        color = if (isBaseline) TempBaselineColor else Color(0xFF9CA3AF),
                        fontSize = 11.5.sp,
                        fontWeight = if (isBaseline) FontWeight.Medium else FontWeight.Normal,
                        textAlign = TextAlign.Start
                    ),
                    maxLines = 1,
                    softWrap = false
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
                    color = TempMutedGrey,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                ),
                maxLines = 1,
                softWrap = false
            )
            TempAxisTickLayout(
                layout = layout,
                textW = layout.size.width.toFloat(),
                index = idx
            )
        }
    }

    // Reusable main-thread draw objects
    val tooltipTimeFormat = remember { SimpleDateFormat("h:mm a", Locale.US) }
    val curvePath = remember { Path() }
    val areaPath = remember { Path() }
    val boltPath = remember { Path() }

    // Directional gesture handling: yields immediately on vertical scroll so LazyColumn stays responsive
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

            fun yForTemp(temp: Float): Float {
                if (!hasValidData || rangeDelta <= 0f) return padTop + plotH * 0.5f
                val delta = temp - baseline
                val norm = ((delta + rangeDelta) / (2f * rangeDelta)).coerceIn(0f, 1f)
                return padTop + plotH * (1f - norm)
            }

            val yBaseline = yForTemp(baseline)
            val dashPx = 4.dp.toPx()
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, dashPx))
            val baselineDashPx = 5.dp.toPx()
            val baselineDashEffect = PathEffect.dashPathEffect(floatArrayOf(baselineDashPx, baselineDashPx))

            // 1. Horizontal Grid Reference Lines & Dashed Baseline
            val baselineLineColor = TempBaselineColor.copy(alpha = 0.65f)
            val gridDeltas = listOf(rangeDelta, rangeDelta / 2f, 0.0f, -rangeDelta / 2f, -rangeDelta)
            for (delta in gridDeltas) {
                val yPos = yForTemp(baseline + delta)
                if (delta == 0.0f) {
                    drawLine(
                        color = baselineLineColor,
                        start = Offset(padLeft, yPos),
                        end = Offset(padLeft + plotW, yPos),
                        strokeWidth = 1.4.dp.toPx(),
                        pathEffect = baselineDashEffect
                    )
                } else {
                    drawLine(
                        color = TempGridColor,
                        start = Offset(padLeft, yPos),
                        end = Offset(padLeft + plotW, yPos),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }

            // Right-aligned Y-axis Reference Labels
            val labelLeftX = padLeft + plotW + 10.dp.toPx()
            for (yInfo in yAxisLabelLayouts) {
                val yPos = yForTemp(yInfo.tempVal)
                drawText(
                    textLayoutResult = yInfo.layout,
                    topLeft = Offset(
                        x = labelLeftX,
                        y = yPos - (yInfo.layout.size.height / 2f)
                    )
                )
            }

            val data = preparedData
            val gaps = data?.gaps ?: emptyList()
            val segments = data?.segments ?: emptyList()
            val lastPoint = data?.lastPoint
            val isLiveActive = isWatchOnWrist && !isCharging

            // 2. Resolve Visual Gap Bands (Off-Wrist vs Charging) + Non-Overlapping Icon Badges
            val minBandW = 10.dp.toPx()
            val liveRightMarginPx = 5.dp.toPx()

            val resolvedBands = resolveVisualTempBands(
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
                val style = when (band.gap.reason) {
                    VitalsGapReason.CHARGING -> TempChargingGapStyle
                    VitalsGapReason.OFF_WRIST -> TempOffWristGapStyle
                    VitalsGapReason.NO_DATA -> TempNoDataGapStyle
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
                    when (band.gap.reason) {
                        VitalsGapReason.CHARGING -> drawTempChargingBoltIcon(
                            center = badgeCenter,
                            sizePx = badgeIconSize,
                            color = style.iconColor,
                            boltPath = boltPath
                        )
                        VitalsGapReason.OFF_WRIST -> drawTempOffWristWatchIcon(
                            center = badgeCenter,
                            sizePx = badgeIconSize,
                            color = style.iconColor
                        )
                        VitalsGapReason.NO_DATA -> drawLine(
                            color = style.iconColor,
                            start = Offset(badgeCenter.x - badgeIconSize * 0.35f, badgeCenter.y),
                            end = Offset(badgeCenter.x + badgeIconSize * 0.35f, badgeCenter.y),
                            strokeWidth = 1.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                    lastDrawnBadgeX = badgeCenterX
                }
            }

            // Build clean non-gap X strips so curves and area fills NEVER bleed into gap bands
            val nonGapStrips = ArrayList<Pair<Float, Float>>(resolvedBands.size + 1)
            var stripCursor = padLeft
            for (band in resolvedBands) {
                if (band.xStart > stripCursor + 0.5f) {
                    nonGapStrips.add(stripCursor to band.xStart)
                }
                stripCursor = maxOf(stripCursor, band.xEnd)
            }
            if (padLeft + plotW > stripCursor + 0.5f) {
                nonGapStrips.add(stripCursor to (padLeft + plotW))
            }

            // 3. Two-Tone Smooth Curve (Warm above baseline, Cool below) Clipped Strictly to Non-Gap Strips
            val verticalBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFFFF7A1A),
                    0.47f to TempBaselineColor,
                    0.53f to TempCoolColor,
                    1.00f to Color(0xFF0EA5E9)
                ),
                startY = padTop,
                endY = padTop + plotH
            )

            val warmAreaBrush = Brush.verticalGradient(
                colors = listOf(
                    TempBaselineColor.copy(alpha = 0.34f),
                    TempBaselineColor.copy(alpha = 0.04f)
                ),
                startY = padTop,
                endY = yBaseline
            )

            val coolAreaBrush = Brush.verticalGradient(
                colors = listOf(
                    TempCoolColor.copy(alpha = 0.06f),
                    Color(0xFF0EA5E9).copy(alpha = 0.36f)
                ),
                startY = yBaseline,
                endY = padTop + plotH
            )

            val lineStroke = Stroke(
                width = 3.2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            val strokePadY = 4.dp.toPx()

            if (hasValidData && segments.isNotEmpty()) {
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
                                val pt = seg[0]
                                val x = xForTime(pt.timeMs)
                                val y = yForTemp(pt.tempF)
                                val ptColor = if (pt.tempF >= baseline) TempBaselineColor else TempCoolColor
                                val isLastSeg = segIdx == segments.lastIndex
                                if (isLastSeg && isLiveActive) {
                                    val startX = (x - 16.dp.toPx()).coerceAtLeast(stripLeft)
                                    if (x - startX >= 2.dp.toPx()) {
                                        drawLine(
                                            color = ptColor,
                                            start = Offset(startX, y),
                                            end = Offset(x, y),
                                            strokeWidth = 3.2.dp.toPx(),
                                            cap = StrokeCap.Round
                                        )
                                    } else {
                                        drawCircle(color = ptColor, radius = 3.5.dp.toPx(), center = Offset(x, y))
                                    }
                                } else {
                                    drawCircle(color = ptColor, radius = 3.5.dp.toPx(), center = Offset(x, y))
                                }
                            } else {
                                curvePath.reset()
                                areaPath.reset()

                                val firstX = xForTime(seg[0].timeMs)
                                val firstY = yForTemp(seg[0].tempF)
                                curvePath.moveTo(firstX, firstY)
                                areaPath.moveTo(firstX, yBaseline)
                                areaPath.lineTo(firstX, firstY)

                                val n = seg.size
                                for (i in 0 until n - 1) {
                                    val p0 = if (i > 0) seg[i - 1] else seg[i]
                                    val p1 = seg[i]
                                    val p2 = seg[i + 1]
                                    val p3 = if (i + 2 < n) seg[i + 2] else seg[i + 1]

                                    val p0x = xForTime(p0.timeMs)
                                    val p0y = yForTemp(p0.tempF)
                                    val p1x = xForTime(p1.timeMs)
                                    val p1y = yForTemp(p1.tempF)
                                    val p2x = xForTime(p2.timeMs)
                                    val p2y = yForTemp(p2.tempF)
                                    val p3x = xForTime(p3.timeMs)
                                    val p3y = yForTemp(p3.tempF)

                                    val currX = maxOf(p1x, p2x)
                                    val c1x = (p1x + (p2x - p0x) / 6f).coerceIn(p1x, currX)
                                    val c2x = (p2x - (p3x - p1x) / 6f).coerceIn(c1x, currX)

                                    // Clamp control Y within segment endpoints to prevent overshoot across baseline
                                    val minSegY = minOf(p1y, p2y).coerceAtLeast(padTop)
                                    val maxSegY = maxOf(p1y, p2y).coerceAtMost(padTop + plotH)
                                    val c1y = (p1y + (p2y - p0y) / 6f).coerceIn(minSegY, maxSegY)
                                    val c2y = (p2y - (p3y - p1y) / 6f).coerceIn(minSegY, maxSegY)

                                    curvePath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)
                                    areaPath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)
                                }

                                val lastX = xForTime(seg[n - 1].timeMs)
                                areaPath.lineTo(lastX, yBaseline)
                                areaPath.close()

                                clipRect(left = stripLeft, top = padTop, right = stripRight, bottom = yBaseline) {
                                    drawPath(path = areaPath, brush = warmAreaBrush)
                                }
                                clipRect(left = stripLeft, top = yBaseline, right = stripRight, bottom = padTop + plotH) {
                                    drawPath(path = areaPath, brush = coolAreaBrush)
                                }
                                drawPath(path = curvePath, brush = verticalBrush, style = lineStroke)
                            }
                        }
                    }
                }
            }

            // 4. Glowing Dot Indicator at actual end of plotted curve (never inside a gap band)
            if (lastPoint != null) {
                val latestCenter = Offset(xForTime(lastPoint.timeMs), yForTemp(lastPoint.tempF))
                val insideVisualBand = resolvedBands.any {
                    latestCenter.x > it.xStart && latestCenter.x < it.xEnd
                }
                if (!insideVisualBand || isLiveActive) {
                    val dotColor = if (lastPoint.tempF >= baseline) TempBaselineColor else TempCoolColor

                    if (isLiveActive) {
                        drawCircle(
                            color = dotColor.copy(alpha = 0.24f),
                            radius = 11.dp.toPx(),
                            center = latestCenter
                        )
                        drawCircle(
                            color = dotColor.copy(alpha = 0.48f),
                            radius = 7.dp.toPx(),
                            center = latestCenter
                        )
                        drawCircle(
                            color = dotColor,
                            radius = 4.2.dp.toPx(),
                            center = latestCenter
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 1.8.dp.toPx(),
                            center = latestCenter
                        )
                    } else {
                        drawCircle(
                            color = dotColor.copy(alpha = 0.85f),
                            radius = 3.5.dp.toPx(),
                            center = latestCenter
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

            fun yForTemp(temp: Float): Float {
                if (!hasValidData || rangeDelta <= 0f) return padTop + plotH * 0.5f
                val delta = temp - baseline
                val norm = ((delta + rangeDelta) / (2f * rangeDelta)).coerceIn(0f, 1f)
                return padTop + plotH * (1f - norm)
            }

            val data = preparedData
            val gaps = data?.gaps ?: emptyList()

            touchXState.value?.let { curX ->
                if (curX in padLeft..(padLeft + plotW)) {
                    val resolvedBands = resolveVisualTempBands(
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
                        val (gapReasonStr, gapColor) = when (hitGap.reason) {
                            VitalsGapReason.CHARGING -> "Watch Charging" to TempChargingIconColor
                            VitalsGapReason.OFF_WRIST -> "Watch Off-Wrist" to TempOffWristAccent
                            VitalsGapReason.NO_DATA -> "No Data" to TempNoDataAccent
                        }
                        val durationMin = ((hitGap.endMs - hitGap.startMs) / 60_000L).toInt().coerceAtLeast(1)
                        val timeSpan = "${tooltipTimeFormat.format(Date(hitGap.startMs))} - ${tooltipTimeFormat.format(Date(hitGap.endMs))} (${durationMin}m)"
                        TempTooltipData(
                            title = gapReasonStr,
                            detail = timeSpan,
                            color = gapColor
                        )
                    } else {
                        val sortedValid = data?.scrubSortedPoints ?: emptyList()
                        val closest = findClosestTempPoint(sortedValid, targetTimeMs)
                        if (closest != null && abs(closest.timestampMs - targetTimeMs) <= gapLimitMs) {
                            val delta = closest.tempF - baseline
                            val deltaStr = String.format(Locale.US, "%+.1f°F", delta)
                            val tempStr = String.format(Locale.US, "%.1f°F", closest.tempF)
                            val title = "$deltaStr ($tempStr)"
                            val detail = tooltipTimeFormat.format(Date(closest.timestampMs))
                            val ptColor = if (closest.tempF >= baseline) TempBaselineColor else TempCoolColor
                            val ptX = xForTime(closest.timestampMs)
                            val curveTemp = sampleTempAtTime(data?.segments ?: emptyList(), closest.timestampMs)
                                ?: closest.tempF
                            scrubberX = ptX
                            scrubDotOffset = Offset(ptX, yForTemp(curveTemp))
                            scrubDotColor = ptColor
                            TempTooltipData(title, detail, ptColor)
                        } else {
                            TempTooltipData(
                                title = "No Reading",
                                detail = tooltipTimeFormat.format(Date(targetTimeMs)),
                                color = TempMutedGrey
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