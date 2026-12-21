package com.chritter.healthvitals

import com.chritter.healthvitals.model.HeartRateData
import com.chritter.healthvitals.model.HeartRateZone
import com.chritter.healthvitals.model.HeartRateZoneCalculator
import com.chritter.healthvitals.model.HeartRateZoneMethod
import com.chritter.healthvitals.model.HrDailyTrend
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateZoneCalculatorTest {

    private val testSource = SourceTag(SourceKind.SAMSUNG, "com.sec.android.app.shealth")

    @Test
    fun sampleProfile_age26_rhr71_computesExactKarvonenBoundaries_and90To100IsResting() {
        val boundaries = HeartRateZoneCalculator.computeBoundaries(
            ageYears = 26,
            restingBpm = 71.0
        )

        assertEquals(26, boundaries.ageYears)
        assertEquals(HeartRateZoneMethod.KARVONEN_HRR, boundaries.method)
        assertEquals(189.8, boundaries.hrMaxBpm, 0.001)
        assertEquals(71.0, boundaries.restingBpm!!, 0.001)
        assertEquals(118.52, boundaries.lightThresholdBpm, 0.001)
        assertEquals(142.28, boundaries.cardioThresholdBpm, 0.001)
        assertEquals(171.98, boundaries.peakThresholdBpm, 0.001)

        // 90-100 bpm must evaluate to Resting
        for (bpm in 90..100) {
            val result = HeartRateZoneCalculator.evaluate(
                currentBpm = bpm.toDouble(),
                ageYears = 26,
                restingBpm = 71.0
            )
            assertEquals("Expected $bpm bpm to be Resting", HeartRateZone.RESTING, result.zone)
        }

        // Continuous threshold checks (no gaps)
        assertEquals(HeartRateZone.RESTING, HeartRateZoneCalculator.classifyRaw(118.0, boundaries))
        assertEquals(HeartRateZone.RESTING, HeartRateZoneCalculator.classifyRaw(boundaries.lightThresholdBpm - 0.01, boundaries))
        assertEquals(HeartRateZone.LIGHT, HeartRateZoneCalculator.classifyRaw(boundaries.lightThresholdBpm, boundaries))
        assertEquals(HeartRateZone.LIGHT, HeartRateZoneCalculator.classifyRaw(119.0, boundaries))
        assertEquals(HeartRateZone.LIGHT, HeartRateZoneCalculator.classifyRaw(boundaries.cardioThresholdBpm - 0.01, boundaries))
        assertEquals(HeartRateZone.CARDIO, HeartRateZoneCalculator.classifyRaw(boundaries.cardioThresholdBpm, boundaries))
        assertEquals(HeartRateZone.CARDIO, HeartRateZoneCalculator.classifyRaw(143.0, boundaries))
        assertEquals(HeartRateZone.CARDIO, HeartRateZoneCalculator.classifyRaw(boundaries.peakThresholdBpm - 0.01, boundaries))
        assertEquals(HeartRateZone.PEAK, HeartRateZoneCalculator.classifyRaw(boundaries.peakThresholdBpm, boundaries))
        assertEquals(HeartRateZone.PEAK, HeartRateZoneCalculator.classifyRaw(172.0, boundaries))
    }

    @Test
    fun missingBirthDate_defaultsToAge30_andTanakaFallbackWhenNoRestingHr() {
        val boundaries = HeartRateZoneCalculator.computeBoundaries(
            ageYears = null,
            restingBpm = null
        )

        assertEquals(30, boundaries.ageYears)
        assertEquals(HeartRateZoneMethod.TANAKA_PCT_HRMAX, boundaries.method)
        assertNull(boundaries.restingBpm)
        assertEquals(187.0, boundaries.hrMaxBpm, 0.001)
        assertEquals(93.5, boundaries.lightThresholdBpm, 0.001)
        assertEquals(130.9, boundaries.cardioThresholdBpm, 0.001)
        assertEquals(158.95, boundaries.peakThresholdBpm, 0.001)

        assertEquals(HeartRateZone.RESTING, HeartRateZoneCalculator.classifyRaw(93.4, boundaries))
        assertEquals(HeartRateZone.LIGHT, HeartRateZoneCalculator.classifyRaw(93.5, boundaries))
        assertEquals(HeartRateZone.CARDIO, HeartRateZoneCalculator.classifyRaw(130.9, boundaries))
        assertEquals(HeartRateZone.PEAK, HeartRateZoneCalculator.classifyRaw(158.95, boundaries))
    }

    @Test
    fun weeklyRestingAverageFallback_usedWhenDirectRestingBpmIsNullOrInvalid() {
        val hr = HeartRateData(
            latestBpm = 95,
            latestTimeMs = 1_000L,
            avgBpm = 95,
            sampleCount = 1,
            bars = emptyList(),
            source = testSource,
            restingBpm = null,
            weeklyResting = listOf(
                HrDailyTrend("M", 68),
                HrDailyTrend("T", 70),
                HrDailyTrend("W", null),
                HrDailyTrend("T", 72)
            )
        )

        val boundaries = HeartRateZoneCalculator.computeBoundaries(ageYears = 26, heart = hr)
        assertEquals(HeartRateZoneMethod.KARVONEN_HRR, boundaries.method)
        assertEquals(70.0, boundaries.restingBpm!!, 0.001)

        // Invalid restingBpm (>= hrMax) falls back to Tanaka %HRmax when no weekly average exists
        val invalidHr = hr.copy(restingBpm = 200, weeklyResting = emptyList())
        val fallbackBoundaries = HeartRateZoneCalculator.computeBoundaries(ageYears = 26, heart = invalidHr)
        assertEquals(HeartRateZoneMethod.TANAKA_PCT_HRMAX, fallbackBoundaries.method)
        assertNull(fallbackBoundaries.restingBpm)
    }

    @Test
    fun hysteresis_upgradesImmediately_andRequiresThreeBpmDropToDowngrade() {
        val boundaries = HeartRateZoneCalculator.computeBoundaries(
            ageYears = 26,
            restingBpm = 71.0
        )
        // lightThreshold = 118.52, cardioThreshold = 142.28, peakThreshold = 171.98

        // Immediate upgrade Resting -> Light
        val upgraded = HeartRateZoneCalculator.classifyWithHysteresis(
            currentBpm = boundaries.lightThresholdBpm,
            boundaries = boundaries,
            previousZone = HeartRateZone.RESTING
        )
        assertEquals(HeartRateZone.LIGHT, upgraded)

        // Dropping 2.9 BPM below threshold holds Light
        val held = HeartRateZoneCalculator.classifyWithHysteresis(
            currentBpm = boundaries.lightThresholdBpm - 2.9,
            boundaries = boundaries,
            previousZone = HeartRateZone.LIGHT
        )
        assertEquals(HeartRateZone.LIGHT, held)

        // Dropping exactly 3.0 BPM below threshold downgrades to Resting
        val downgraded = HeartRateZoneCalculator.classifyWithHysteresis(
            currentBpm = boundaries.lightThresholdBpm - 3.0,
            boundaries = boundaries,
            previousZone = HeartRateZone.LIGHT
        )
        assertEquals(HeartRateZone.RESTING, downgraded)

        // Multi-zone drop from Peak (171.98) to 140.0 (below Peak-3, but above Cardio-3 = 139.28)
        // stops at Cardio instead of dropping past Cardio into Light
        val steppedDown = HeartRateZoneCalculator.classifyWithHysteresis(
            currentBpm = 140.0,
            boundaries = boundaries,
            previousZone = HeartRateZone.PEAK
        )
        assertEquals(HeartRateZone.CARDIO, steppedDown)
    }

    @Test
    fun progressFraction_alignsVisuallyWithActiveZonePillEvenUnderHysteresis() {
        val boundaries = HeartRateZoneCalculator.computeBoundaries(
            ageYears = 26,
            restingBpm = 71.0
        )

        val resting95 = boundaries.progressFraction(95.0, HeartRateZone.RESTING)
        assertTrue("95 bpm fraction ($resting95) should be in [0.0, 0.25]", resting95 in 0f..0.25f)

        val light130 = boundaries.progressFraction(130.0, HeartRateZone.LIGHT)
        assertTrue("130 bpm fraction ($light130) should be in [0.25, 0.50]", light130 in 0.25f..0.50f)

        // Held in Light at 117 bpm via hysteresis -> clamped inside Light segment [0.25, 0.50]
        val heldLight117 = boundaries.progressFraction(117.0, HeartRateZone.LIGHT)
        assertEquals(0.25f, heldLight117, 0.0001f)

        val cardio155 = boundaries.progressFraction(155.0, HeartRateZone.CARDIO)
        assertTrue("155 bpm fraction ($cardio155) should be in [0.50, 0.75]", cardio155 in 0.50f..0.75f)

        val peak180 = boundaries.progressFraction(180.0, HeartRateZone.PEAK)
        assertTrue("180 bpm fraction ($peak180) should be in [0.75, 1.0]", peak180 in 0.75f..1.0f)
    }
}
