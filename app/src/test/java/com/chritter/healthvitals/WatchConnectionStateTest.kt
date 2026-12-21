package com.chritter.healthvitals

import com.chritter.healthvitals.data.WatchConnectionStatus
import com.chritter.healthvitals.data.WatchVitalsRepository
import com.chritter.healthvitals.data.WatchVitalsState
import com.chritter.healthvitals.data.shouldClearNodeReachability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchConnectionStateTest {

    private val baseNowMs = 1_760_000_000_000L

    @Test
    fun nodeCheckDebounce_singleFailureHoldsReachable() {
        assertFalse(
            shouldClearNodeReachability(
                consecutiveFailures = 1,
                lastPacketReceivedMs = 0L,
                nowMs = baseNowMs
            )
        )
    }

    @Test
    fun nodeCheckDebounce_twoFailuresWithoutRecentPacketClearsReachable() {
        assertTrue(
            shouldClearNodeReachability(
                consecutiveFailures = 2,
                lastPacketReceivedMs = baseNowMs - WatchVitalsRepository.NODE_PACKET_RECENT_GRACE_MS - 1_000L,
                nowMs = baseNowMs
            )
        )
    }

    @Test
    fun nodeCheckDebounce_twoFailuresWithRecentPacketHoldsReachable() {
        assertFalse(
            shouldClearNodeReachability(
                consecutiveFailures = 2,
                lastPacketReceivedMs = baseNowMs - 5_000L,
                nowMs = baseNowMs
            )
        )
    }

    @Test
    fun nodeCheckDebounce_twoFailuresNeverReceivedPacketClearsReachable() {
        assertTrue(
            shouldClearNodeReachability(
                consecutiveFailures = 2,
                lastPacketReceivedMs = 0L,
                nowMs = baseNowMs
            )
        )
    }

    @Test
    fun healthConnectFallback_recentLastUpdatedWithoutPacketDoesNotSpoofLiveState() {
        val state = WatchVitalsState(
            isNodeReachable = true,
            lastUpdated = baseNowMs - 5_000L,
            lastPacketReceivedMs = 0L
        )
        assertEquals(0L, state.lastSeenMs)
        assertFalse(state.isStreamLive(baseNowMs))
        assertFalse(state.isStreamFresh(baseNowMs))
        assertFalse(state.isEffectivelyConnected(baseNowMs))
        assertEquals(WatchConnectionStatus.CONNECTED_DELAYED, state.connectionStatus(baseNowMs))
    }

    @Test
    fun historicalBackfillTimestamp_doesNotAffectFreshnessOrLiveStatus() {
        val state = WatchVitalsState(
            isNodeReachable = true,
            lastUpdated = baseNowMs - 3_600_000L, // 1h old backfilled reading
            lastPacketReceivedMs = baseNowMs - 10_000L // real batch packet just arrived
        )
        assertEquals(baseNowMs - 10_000L, state.lastSeenMs)
        assertTrue(state.isStreamLive(baseNowMs))
        assertTrue(state.isEffectivelyConnected(baseNowMs))
        assertEquals(WatchConnectionStatus.CONNECTED_LIVE, state.connectionStatus(baseNowMs))
    }

    @Test
    fun recentLastUpdatedCannotRescueStalePacketReceipt() {
        val state = WatchVitalsState(
            isNodeReachable = true,
            lastUpdated = baseNowMs - 1_000L, // e.g., HC fallback or clock-skewed timestamp
            lastPacketReceivedMs = baseNowMs - WatchVitalsRepository.CONNECTION_STALE_TIMEOUT_MS - 1_000L
        )
        assertFalse(state.isStreamLive(baseNowMs))
        assertFalse(state.isStreamFresh(baseNowMs))
        assertFalse(state.isEffectivelyConnected(baseNowMs))
        assertEquals(WatchConnectionStatus.CONNECTED_DELAYED, state.connectionStatus(baseNowMs))
    }

    @Test
    fun staleTimeoutTransitions_liveToDelayedToStale() {
        val liveBoundary = WatchVitalsRepository.CONNECTION_LIVE_TIMEOUT_MS
        val staleBoundary = WatchVitalsRepository.CONNECTION_STALE_TIMEOUT_MS
        val state = WatchVitalsState(
            isNodeReachable = true,
            lastPacketReceivedMs = baseNowMs
        )

        // Exactly at live timeout: still CONNECTED_LIVE and effectively connected
        assertEquals(
            WatchConnectionStatus.CONNECTED_LIVE,
            state.connectionStatus(baseNowMs + liveBoundary)
        )
        assertTrue(state.isEffectivelyConnected(baseNowMs + liveBoundary))

        // 1ms past live timeout, still inside stale timeout: CONNECTED_DELAYED, still effectively connected
        assertEquals(
            WatchConnectionStatus.CONNECTED_DELAYED,
            state.connectionStatus(baseNowMs + liveBoundary + 1L)
        )
        assertTrue(state.isEffectivelyConnected(baseNowMs + liveBoundary + 1L))

        // Exactly at stale timeout: CONNECTED_DELAYED, still effectively connected
        assertEquals(
            WatchConnectionStatus.CONNECTED_DELAYED,
            state.connectionStatus(baseNowMs + staleBoundary)
        )
        assertTrue(state.isEffectivelyConnected(baseNowMs + staleBoundary))

        // 1ms past stale timeout: CONNECTED_DELAYED (node still reachable), NOT effectively connected
        assertEquals(
            WatchConnectionStatus.CONNECTED_DELAYED,
            state.connectionStatus(baseNowMs + staleBoundary + 1L)
        )
        assertFalse(state.isEffectivelyConnected(baseNowMs + staleBoundary + 1L))
    }

    @Test
    fun unreachableNode_reportsDisconnectedEvenWithRecentPacket() {
        val state = WatchVitalsState(
            isNodeReachable = false,
            lastPacketReceivedMs = baseNowMs - 5_000L
        )
        assertFalse(state.isEffectivelyConnected(baseNowMs))
        assertEquals(WatchConnectionStatus.DISCONNECTED, state.connectionStatus(baseNowMs))
    }
}
