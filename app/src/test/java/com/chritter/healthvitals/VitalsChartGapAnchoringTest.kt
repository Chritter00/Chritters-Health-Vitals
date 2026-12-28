package com.chritter.healthvitals

import com.chritter.healthvitals.chart.DeviceStatusInterval
import com.chritter.healthvitals.chart.VitalsGapReason
import com.chritter.healthvitals.model.TimestampedStressPoint
import com.chritter.healthvitals.model.TimestampedTempPoint
import com.chritter.healthvitals.ui.StressGapKind
import com.chritter.healthvitals.ui.prepareSkinTempChartData
import com.chritter.healthvitals.ui.prepareStressChartData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitalsChartGapAnchoringTest {

    private val minuteMs = 60_000L
    private val hourMs = 3_600_000L

    @Test
    fun stressChart_anchorsSegmentsFlushToOffWristAndChargingGaps() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 24 * hourMs
        val gapStart = windowStart + 6 * hourMs + 12 * minuteMs
        val gapEnd = windowStart + 7 * hourMs + 15 * minuteMs
        val gapLimitMs = 30 * minuteMs

        val points = listOf(
            // Pre-gap readings in the 6:00-6:15 bucket (avgTime ~ 6:05, well before 6:12)
            TimestampedStressPoint(windowStart + 6 * hourMs + 1 * minuteMs, 42, 35, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 6 * hourMs + 5 * minuteMs, 48, 32, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 6 * hourMs + 9 * minuteMs, 50, 30, isOnWrist = true, isCharging = false),
            // Post-gap readings in the 7:15-7:30 bucket (avgTime ~ 7:22, well after 7:15)
            TimestampedStressPoint(windowStart + 7 * hourMs + 18 * minuteMs, 30, 45, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 7 * hourMs + 24 * minuteMs, 34, 43, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 7 * hourMs + 28 * minuteMs, 32, 44, isOnWrist = true, isCharging = false)
        )

        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val data = prepareStressChartData(
            points = points,
            timestampedSkinTempPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 24,
            gapLimitMs = gapLimitMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, data.segments.size)
        val preSeg = data.segments[0]
        val postSeg = data.segments[1]

        assertEquals(gapStart, preSeg.last().timeMs)
        assertEquals(preSeg[preSeg.lastIndex - 1].score, preSeg.last().score, 0.001f)

        assertEquals(gapEnd, postSeg.first().timeMs)
        assertEquals(postSeg[1].score, postSeg.first().score, 0.001f)
    }

    @Test
    fun skinTempChart_anchorsSegmentsFlushToGapBoundaries() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 24 * hourMs
        val gapStart = windowStart + 10 * hourMs + 8 * minuteMs
        val gapEnd = windowStart + 11 * hourMs + 2 * minuteMs
        val gapLimitMs = 30 * minuteMs

        val points = listOf(
            TimestampedTempPoint(windowStart + 10 * hourMs + 1 * minuteMs, 95.2f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(windowStart + 10 * hourMs + 4 * minuteMs, 95.4f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(windowStart + 11 * hourMs + 6 * minuteMs, 94.8f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(windowStart + 11 * hourMs + 9 * minuteMs, 94.9f, isOnWrist = true, isCharging = false)
        )

        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.OFF_WRIST
            )
        )

        val data = prepareSkinTempChartData(
            timestampedPoints = points,
            timestampedStressPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            history = emptyList(),
            currentTemp = 95.0f,
            baselineTemp = 95.0f,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 24,
            lastWristOnTimeMs = 0L,
            gapLimitMs = gapLimitMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, data.segments.size)
        val preSeg = data.segments[0]
        val postSeg = data.segments[1]

        assertEquals(gapStart, preSeg.last().timeMs)
        assertEquals(preSeg[preSeg.lastIndex - 1].tempF, preSeg.last().tempF, 0.001f)

        assertEquals(gapEnd, postSeg.first().timeMs)
        assertEquals(postSeg[1].tempF, postSeg.first().tempF, 0.001f)
    }

    @Test
    fun stressAndTempCharts_anchorPreGapReading25MinutesBeforeOffWristGap() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowEnd - 2 * hourMs
        val gapEnd = windowEnd - 1 * hourMs
        val gapLimitMs = 15 * minuteMs // 6h timeline limit

        // Reading 25m before gapStart (> 15m gapLimitMs, < 60m status transition window)
        val prePointTime = gapStart - 25 * minuteMs
        val postPointTime = gapEnd + 5 * minuteMs

        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.OFF_WRIST
            )
        )

        val stressData = prepareStressChartData(
            points = listOf(
                TimestampedStressPoint(prePointTime, 40, 38, isOnWrist = true, isCharging = false),
                TimestampedStressPoint(postPointTime, 35, 42, isOnWrist = true, isCharging = false),
                TimestampedStressPoint(windowEnd - 5 * minuteMs, 36, 41, isOnWrist = true, isCharging = false)
            ),
            timestampedSkinTempPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = gapLimitMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, stressData.segments.size)
        assertEquals(gapStart, stressData.segments[0].last().timeMs)
        assertEquals(gapEnd, stressData.segments[1].first().timeMs)

        val tempData = prepareSkinTempChartData(
            timestampedPoints = listOf(
                TimestampedTempPoint(prePointTime, 95.1f, isOnWrist = true, isCharging = false),
                TimestampedTempPoint(postPointTime, 94.7f, isOnWrist = true, isCharging = false),
                TimestampedTempPoint(windowEnd - 5 * minuteMs, 94.8f, isOnWrist = true, isCharging = false)
            ),
            timestampedStressPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            history = emptyList(),
            currentTemp = 94.8f,
            baselineTemp = 95.0f,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            lastWristOnTimeMs = 0L,
            gapLimitMs = gapLimitMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, tempData.segments.size)
        assertEquals(gapStart, tempData.segments[0].last().timeMs)
        assertEquals(gapEnd, tempData.segments[1].first().timeMs)
    }

    @Test
    fun downsampleStressPointsForHistory_preservesPostChargingPointsAcross6hWindow() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowStart + 10 * minuteMs
        val gapEnd = windowStart + 45 * minuteMs

        val rawPoints = ArrayList<TimestampedStressPoint>()
        // Pre-charging points
        rawPoints.add(TimestampedStressPoint(windowStart + 5 * minuteMs, 40, 38, isOnWrist = true, isCharging = false))
        // High-frequency post-charging points every 5 seconds for ~5 hours (~3600 points > 1500)
        var t = gapEnd + 30_000L
        while (t <= windowEnd) {
            rawPoints.add(TimestampedStressPoint(t, 38, 42, isOnWrist = true, isCharging = false))
            t += 5_000L
        }

        val downsampled = com.chritter.healthvitals.data.downsampleStressPointsForHistory(rawPoints, maxPoints = 1500)
        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val stressData = prepareStressChartData(
            points = downsampled,
            timestampedSkinTempPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, stressData.segments.size)
        assertEquals(gapStart, stressData.segments[0].last().timeMs)
        assertEquals(gapEnd, stressData.segments[1].first().timeMs)
    }

    @Test
    fun downsampleSkinTempPointsForHistory_preservesPostChargingPointsAcross6hWindow() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowStart + 10 * minuteMs
        val gapEnd = windowStart + 45 * minuteMs

        val rawPoints = ArrayList<TimestampedTempPoint>()
        // Pre-charging points
        rawPoints.add(TimestampedTempPoint(windowStart + 5 * minuteMs, 91.2f, isOnWrist = true, isCharging = false))
        // High-frequency post-charging points every 2 seconds for ~5 hours (~9000 points > 1500)
        var t = gapEnd + 30_000L
        while (t <= windowEnd) {
            rawPoints.add(TimestampedTempPoint(t, 91.6f, isOnWrist = true, isCharging = false))
            t += 2_000L
        }

        val downsampled = com.chritter.healthvitals.data.downsampleSkinTempPointsForHistory(rawPoints, maxPoints = 1500)
        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val tempData = prepareSkinTempChartData(
            timestampedPoints = downsampled,
            timestampedStressPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            history = emptyList(),
            currentTemp = 91.6f,
            baselineTemp = 91.0f,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            lastWristOnTimeMs = 0L,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, tempData.segments.size)
        assertEquals(gapStart, tempData.segments[0].last().timeMs)
        assertEquals(gapEnd, tempData.segments[1].first().timeMs)
    }

    @Test
    fun stressChart_showsCalibratingBandAfterChargingGapWhenTempPointsExist() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowStart + 1 * hourMs
        val gapEnd = windowStart + 2 * hourMs

        val stressPoints = listOf(
            TimestampedStressPoint(windowStart + 15 * minuteMs, 42, 35, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 35 * minuteMs, 41, 36, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 55 * minuteMs, 40, 38, isOnWrist = true, isCharging = false)
        )
        val tempPoints = ArrayList<TimestampedTempPoint>().apply {
            add(TimestampedTempPoint(windowStart + 30 * minuteMs, 95.0f, isOnWrist = true, isCharging = false))
            var t = gapEnd + 15 * minuteMs
            while (t < windowEnd) {
                add(TimestampedTempPoint(t, 95.1f, isOnWrist = true, isCharging = false))
                t += 15 * minuteMs
            }
        }
        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val data = prepareStressChartData(
            points = stressPoints,
            timestampedSkinTempPoints = tempPoints,
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, data.gaps.size)
        assertEquals(StressGapKind.CHARGING, data.gaps[0].kind)
        assertEquals(gapStart, data.gaps[0].startMs)
        assertEquals(gapEnd, data.gaps[0].endMs)

        assertEquals(StressGapKind.CALIBRATING, data.gaps[1].kind)
        assertEquals(gapEnd, data.gaps[1].startMs)
        assertEquals(windowEnd, data.gaps[1].endMs)

        assertEquals(1, data.segments.size)
        assertEquals(gapStart, data.segments[0].last().timeMs)
    }

    @Test
    fun stressChart_showsCalibratingBandBetweenChargingGapAndResumedStress() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowStart + 1 * hourMs
        val gapEnd = windowStart + 2 * hourMs
        val resumedMs = windowStart + 3 * hourMs + 30 * minuteMs

        val stressPoints = listOf(
            TimestampedStressPoint(windowStart + 15 * minuteMs, 42, 35, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowStart + 45 * minuteMs, 42, 35, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(resumedMs, 38, 42, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(resumedMs + 45 * minuteMs, 37, 43, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(resumedMs + 90 * minuteMs, 36, 44, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowEnd - 10 * minuteMs, 36, 44, isOnWrist = true, isCharging = false)
        )
        val tempPoints = ArrayList<TimestampedTempPoint>().apply {
            var t = gapEnd + 15 * minuteMs
            while (t < resumedMs) {
                add(TimestampedTempPoint(t, 95.0f, isOnWrist = true, isCharging = false))
                t += 15 * minuteMs
            }
        }
        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val data = prepareStressChartData(
            points = stressPoints,
            timestampedSkinTempPoints = tempPoints,
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = statusIntervals
        )

        assertEquals(2, data.gaps.size)
        assertEquals(StressGapKind.CHARGING, data.gaps[0].kind)
        assertEquals(StressGapKind.CALIBRATING, data.gaps[1].kind)
        assertEquals(gapEnd, data.gaps[1].startMs)
        assertEquals(resumedMs - 1L, data.gaps[1].endMs)

        assertEquals(2, data.segments.size)
        assertEquals(gapStart, data.segments[0].last().timeMs)
        assertEquals(resumedMs - 1L, data.segments[1].first().timeMs)
    }

    @Test
    fun stressChart_showsCalibratingBandForIntermediateHoleWithTempPoints() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val preEndMs = windowStart + 1 * hourMs
        val postStartMs = windowStart + 3 * hourMs

        val stressPoints = listOf(
            TimestampedStressPoint(windowStart + 15 * minuteMs, 44, 34, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(preEndMs, 43, 36, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(postStartMs, 35, 45, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(postStartMs + 45 * minuteMs, 34, 46, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(postStartMs + 90 * minuteMs, 35, 45, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(postStartMs + 135 * minuteMs, 34, 46, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowEnd - 15 * minuteMs, 34, 46, isOnWrist = true, isCharging = false)
        )
        val tempPoints = ArrayList<TimestampedTempPoint>().apply {
            var t = preEndMs + 15 * minuteMs
            while (t < postStartMs) {
                add(TimestampedTempPoint(t, 95.1f, isOnWrist = true, isCharging = false))
                t += 15 * minuteMs
            }
        }

        val data = prepareStressChartData(
            points = stressPoints,
            timestampedSkinTempPoints = tempPoints,
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = emptyList()
        )

        assertEquals(1, data.gaps.size)
        assertEquals(StressGapKind.CALIBRATING, data.gaps[0].kind)
        assertEquals(preEndMs + 1L, data.gaps[0].startMs)
        assertEquals(postStartMs - 1L, data.gaps[0].endMs)

        assertEquals(2, data.segments.size)
        assertEquals(preEndMs + 1L, data.segments[0].last().timeMs)
        assertEquals(postStartMs - 1L, data.segments[1].first().timeMs)
    }

    @Test
    fun stressChart_showsCalibratingBandWhenOnlyTempPointsExist() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val firstTempMs = windowStart + 2 * hourMs

        val tempPoints = ArrayList<TimestampedTempPoint>().apply {
            var t = firstTempMs
            while (t < windowEnd) {
                add(TimestampedTempPoint(t, 95.2f, isOnWrist = true, isCharging = false))
                t += 15 * minuteMs
            }
        }

        val data = prepareStressChartData(
            points = emptyList(),
            timestampedSkinTempPoints = tempPoints,
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = emptyList()
        )

        assertTrue(data.segments.isEmpty())
        assertEquals(1, data.gaps.size)
        assertEquals(StressGapKind.CALIBRATING, data.gaps[0].kind)
        assertEquals(firstTempMs, data.gaps[0].startMs)
        assertEquals(windowEnd, data.gaps[0].endMs)
    }

    @Test
    fun stressChart_showsLiveCalibratingBandWhenCalibratingFlagActive() {
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 6 * hourMs
        val gapStart = windowStart + 4 * hourMs
        val gapEnd = windowEnd - 15 * minuteMs

        val stressPoints = listOf(
            TimestampedStressPoint(windowStart + 3 * hourMs + 50 * minuteMs, 42, 35, isOnWrist = true, isCharging = false)
        )
        val statusIntervals = listOf(
            DeviceStatusInterval(
                startTimeMs = gapStart,
                endTimeMs = gapEnd,
                reason = VitalsGapReason.CHARGING
            )
        )

        val data = prepareStressChartData(
            points = stressPoints,
            timestampedSkinTempPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 6,
            gapLimitMs = 15 * minuteMs,
            statusIntervals = statusIntervals,
            isCalibrating = true
        )

        assertEquals(2, data.gaps.size)
        assertEquals(StressGapKind.CHARGING, data.gaps[0].kind)
        assertEquals(StressGapKind.CALIBRATING, data.gaps[1].kind)
        assertEquals(gapEnd, data.gaps[1].startMs)
        assertEquals(windowEnd, data.gaps[1].endMs)
        assertEquals(1, data.segments.size)
        assertEquals(gapStart, data.segments[0].last().timeMs)
    }

    @Test
    fun bothCharts_doNotBackfillChargingEndWithoutStartInsideWindowToLeftEdge() {
        // Simulates a 24h rolling window where a CHARGING interval started before windowStart
        // and ended at 9:12 AM, with valid readings before 00:54 and after 09:12 (missing/delayed 00:54-08:18).
        val windowStart = 1_700_000_000_000L
        val windowEnd = windowStart + 24 * hourMs
        val sleepStartMs = windowStart + 1 * hourMs // e.g., ~00:54 relative
        val sleepResumeMs = windowStart + 8 * hourMs + 24 * minuteMs // e.g., ~08:18 relative
        val chargingEndMs = windowStart + 9 * hourMs + 18 * minuteMs // e.g., ~09:12 relative

        val stressPoints = listOf(
            TimestampedStressPoint(sleepStartMs, 38, 42, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(sleepResumeMs, 36, 44, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(chargingEndMs + 5 * minuteMs, 40, 38, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(windowEnd - 15 * minuteMs, 41, 37, isOnWrist = true, isCharging = false)
        )
        val tempPoints = listOf(
            TimestampedTempPoint(sleepStartMs, 95.1f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(sleepResumeMs, 95.0f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(chargingEndMs + 5 * minuteMs, 94.9f, isOnWrist = true, isCharging = false),
            TimestampedTempPoint(windowEnd - 15 * minuteMs, 95.0f, isOnWrist = true, isCharging = false)
        )

        // Charging interval whose start precedes the 24h window and ends at 9:12 AM
        val staleChargingInterval = listOf(
            DeviceStatusInterval(
                startTimeMs = windowStart - 2 * hourMs,
                endTimeMs = chargingEndMs,
                reason = VitalsGapReason.CHARGING
            )
        )

        val stressData = prepareStressChartData(
            points = stressPoints,
            timestampedSkinTempPoints = tempPoints,
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 24,
            gapLimitMs = 30 * minuteMs,
            statusIntervals = staleChargingInterval
        )
        val tempData = prepareSkinTempChartData(
            timestampedPoints = tempPoints,
            timestampedStressPoints = stressPoints,
            isWatchOnWrist = true,
            isCharging = false,
            history = emptyList(),
            currentTemp = 95.0f,
            baselineTemp = 95.0f,
            windowStartMs = windowStart,
            windowEndMs = windowEnd,
            timelineHours = 24,
            lastWristOnTimeMs = 0L,
            gapLimitMs = 30 * minuteMs,
            statusIntervals = staleChargingInterval
        )

        assertTrue(
            "Stress chart must not backfill CHARGING to windowStartMs",
            stressData.gaps.none { it.kind == StressGapKind.CHARGING }
        )
        assertTrue(
            "Skin Temp chart must not backfill CHARGING to windowStartMs",
            tempData.gaps.none { it.reason == VitalsGapReason.CHARGING }
        )
        assertTrue(
            "Stress chart should represent delayed overnight data as NO_DATA",
            stressData.gaps.any { it.kind == StressGapKind.NO_DATA && it.startMs == sleepStartMs && it.endMs == sleepResumeMs }
        )
        assertTrue(
            "Skin Temp chart should represent delayed overnight data as NO_DATA",
            tempData.gaps.any { it.reason == VitalsGapReason.NO_DATA && it.startMs == sleepStartMs && it.endMs == sleepResumeMs }
        )
    }

    @Test
    fun bothCharts_doNotMergeLongSilentBlackoutIntoUnbackedChargingPoint() {
        val windowStart = 1_700_000_000_000L
        val singleChargingMs = windowStart + 2 * hourMs
        val resumedMs = windowStart + 9 * hourMs

        val stressPoints = listOf(
            TimestampedStressPoint(windowStart + 1 * hourMs, 39, 41, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(singleChargingMs, 0, 0, isOnWrist = false, isCharging = true),
            TimestampedStressPoint(resumedMs, 40, 39, isOnWrist = true, isCharging = false),
            TimestampedStressPoint(resumedMs + 30 * minuteMs, 40, 39, isOnWrist = true, isCharging = false)
        )

        val gaps = com.chritter.healthvitals.chart.calculateUnifiedChartGaps(
            stressPoints = stressPoints,
            tempPoints = emptyList(),
            isWatchOnWrist = true,
            isCharging = false,
            windowStartMs = windowStart,
            windowEndMs = resumedMs + 45 * minuteMs,
            gapLimitMs = 30 * minuteMs,
            statusIntervals = emptyList()
        )

        val chargingGaps = gaps.filter { it.reason == VitalsGapReason.CHARGING }
        assertEquals(1, chargingGaps.size)
        assertEquals(singleChargingMs, chargingGaps[0].startMs)
        assertEquals(singleChargingMs + minuteMs, chargingGaps[0].endMs)

        val noDataGaps = gaps.filter { it.reason == VitalsGapReason.NO_DATA }
        assertTrue("Long silent gap after single charging point should be NO_DATA", noDataGaps.isNotEmpty())
        assertTrue(noDataGaps.any { it.endMs == resumedMs })
    }
}
