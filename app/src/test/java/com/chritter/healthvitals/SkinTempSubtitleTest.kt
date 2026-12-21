package com.chritter.healthvitals

import androidx.compose.ui.graphics.Color
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.ui.resolveSkinTempSubtitle
import org.junit.Assert.assertEquals
import org.junit.Test

class SkinTempSubtitleTest {

    @Test
    fun charging_showsWatchChargingPausedInAmberWithoutBaseline() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = false,
            isCharging = true,
            skinTempF = 90.8f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("Watch Charging — paused", result.text)
        assertEquals(Color(0xFFFF9500), result.color)
    }

    @Test
    fun onWristAndCharging_prioritizesWatchChargingPausedInAmber() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = true,
            skinTempF = 90.8f,
            skinTempBaselineF = 88.3f,
            readingAgeStr = " • Last reading: 2m ago"
        )
        assertEquals("Watch Charging — paused • Last reading: 2m ago", result.text)
        assertEquals(Color(0xFFFF9500), result.color)
    }

    @Test
    fun offWrist_showsOffWristPausedInAmberWithoutBaseline() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = false,
            isCharging = false,
            skinTempF = 88.3f,
            skinTempBaselineF = 89.0f
        )
        assertEquals("Off Wrist — paused", result.text)
        assertEquals(Color(0xFFFF9500), result.color)
    }

    @Test
    fun onWrist_noBaseline_showsEstablishingBaselineInNeutralGray() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 90.8f,
            skinTempBaselineF = 0f
        )
        assertEquals("On Wrist • Establishing baseline", result.text)
        assertEquals(Palette.TextSecondary, result.color)
    }

    @Test
    fun onWrist_aboveBaseline_showsPositiveDeltaInWarmOrange() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 94.4f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("+6.1°F vs baseline", result.text)
        assertEquals(Color(0xFFFF9500), result.color)
    }

    @Test
    fun onWrist_belowBaseline_showsNegativeDeltaInCoolBlue() {
        val result = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 87.1f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("-1.2°F vs baseline", result.text)
        assertEquals(Color(0xFF38BDF8), result.color)
    }

    @Test
    fun onWrist_withinNeutralBand_showsDeltaInNeutralGray() {
        val slightlyAbove = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 88.5f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("+0.2°F vs baseline", slightlyAbove.text)
        assertEquals(Palette.TextSecondary, slightlyAbove.color)

        val slightlyBelow = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 88.1f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("-0.2°F vs baseline", slightlyBelow.text)
        assertEquals(Palette.TextSecondary, slightlyBelow.color)

        val nearZero = resolveSkinTempSubtitle(
            isWatchOnWrist = true,
            isCharging = false,
            skinTempF = 88.28f,
            skinTempBaselineF = 88.3f
        )
        assertEquals("+0.0°F vs baseline", nearZero.text)
        assertEquals(Palette.TextSecondary, nearZero.color)
    }
}
