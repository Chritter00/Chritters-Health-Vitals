package com.chritter.healthvitals

import com.chritter.healthvitals.data.SleepSessionResolver
import com.chritter.healthvitals.model.SleepData
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SleepSessionAndScoreTest {

    private val zone = ZoneId.of("America/Chicago")
    private val samSource = SourceTag(SourceKind.SAMSUNG, "com.sec.android.app.shealth")

    @Test
    fun subMinuteStageSegments_doNotLoseDurationToTruncation() {
        val start = ZonedDateTime.of(2026, 12, 14, 2, 30, 0, 0, zone).toInstant().toEpochMilli()
        val stages = mutableListOf<SleepSessionResolver.RawStage>()
        var cursor = start + 18 * 60_000L // 18m latency before first sleep stage

        // 40 segments of 1m 45s (105s) each = 70 minutes total.
        // Old .toMinutes() per segment would yield 40 * 1m = 40m (losing 30m).
        repeat(40) { idx ->
            val end = cursor + 105_000L
            val kind = when (idx % 3) {
                0 -> SleepSessionResolver.StageKind.DEEP
                1 -> SleepSessionResolver.StageKind.LIGHT
                else -> SleepSessionResolver.StageKind.REM
            }
            stages += SleepSessionResolver.RawStage(cursor, end, kind)
            cursor = end
        }
        val sessionEnd = cursor

        val resolved = SleepSessionResolver.resolveLatestEpisode(
            sessions = listOf(
                SleepSessionResolver.RawSession(
                    startMs = start,
                    endMs = sessionEnd,
                    stages = stages,
                    originPackage = "com.sec.android.app.shealth"
                )
            ),
            defaultSource = samSource
        )

        assertNotNull(resolved)
        resolved!!
        assertEquals(70L, resolved.asleepMin)
        assertEquals(18L, resolved.latencyMin)
        assertEquals(18L, resolved.awakeMin)
    }

    @Test
    fun overlappingStages_areNotDoubleCounted_andMultiSegmentEpisodeMerges() {
        val t0 = ZonedDateTime.of(2026, 12, 14, 2, 30, 0, 0, zone).toInstant().toEpochMilli()
        val seg1End = t0 + 180 * 60_000L // 3h
        val seg2Start = seg1End + 15 * 60_000L // 15m gap
        val seg2End = seg2Start + 120 * 60_000L // 2h

        val session1 = SleepSessionResolver.RawSession(
            startMs = t0,
            endMs = seg1End,
            stages = listOf(
                // Overlapping DEEP (60m) and SLEEPING (90m) -> should count 60m DEEP + 30m SLEEPING = 90m, not 150m
                SleepSessionResolver.RawStage(t0, t0 + 60 * 60_000L, SleepSessionResolver.StageKind.DEEP),
                SleepSessionResolver.RawStage(t0, t0 + 90 * 60_000L, SleepSessionResolver.StageKind.SLEEPING),
                SleepSessionResolver.RawStage(t0 + 90 * 60_000L, seg1End, SleepSessionResolver.StageKind.LIGHT)
            ),
            originPackage = "com.sec.android.app.shealth"
        )
        val session2 = SleepSessionResolver.RawSession(
            startMs = seg2Start,
            endMs = seg2End,
            stages = listOf(
                SleepSessionResolver.RawStage(seg2Start, seg2End, SleepSessionResolver.StageKind.REM)
            ),
            originPackage = "com.sec.android.app.shealth"
        )

        val resolved = SleepSessionResolver.resolveLatestEpisode(
            sessions = listOf(session1, session2),
            defaultSource = samSource
        )!!

        assertEquals(t0, resolved.startMs)
        assertEquals(seg2End, resolved.endMs)
        assertEquals(60L, resolved.deepMin)
        assertEquals(90L, resolved.lightMin)
        assertEquals(120L, resolved.remMin)
        // 60 deep + 30 generic + 90 light + 120 rem = 300m
        assertEquals(300L, resolved.asleepMin)
        // 15m gap in window is awake
        assertEquals(15L, resolved.awakeMin)
    }

    @Test
    fun samsungHealthReferenceNight_scoresRealisticallyNear89() {
        // 02:30 - 11:04 (8h 34m = 514m), 7h 51m (471m) asleep, Deep 2h 16m (136m),
        // REM 2h 28m (148m), Light 3h 07m (187m), Awake 43m, Latency 18m
        val startMs = ZonedDateTime.of(2026, 12, 14, 2, 30, 0, 0, zone).toInstant().toEpochMilli()
        val endMs = ZonedDateTime.of(2026, 12, 14, 11, 4, 0, 0, zone).toInstant().toEpochMilli()

        val sleep = SleepData(
            startMs = startMs,
            endMs = endMs,
            asleepMin = 471L,
            awakeMin = 43L,
            lightMin = 187L,
            deepMin = 136L,
            remMin = 148L,
            hasStages = true,
            source = samSource,
            latencyMin = 18L
        )

        val score = sleep.resolvedScore(zone)
        assertTrue("Expected realistic score in 85..92, got $score", score in 85..92)
        assertTrue("Score with 43m awake and 18m latency must not peg at 100", score < 95)
    }

    @Test
    fun tierLabels_matchStandardTiers() {
        assertEquals("Excellent", SleepData.tierLabel(100))
        assertEquals("Excellent", SleepData.tierLabel(90))
        assertEquals("Good", SleepData.tierLabel(89))
        assertEquals("Good", SleepData.tierLabel(80))
        assertEquals("Fair", SleepData.tierLabel(79))
        assertEquals("Fair", SleepData.tierLabel(60))
        assertEquals("Needs Attention", SleepData.tierLabel(59))
        assertEquals("Needs Attention", SleepData.tierLabel(0))
    }
}
