package app.aaps.plugins.dexcomg7.driver.warmup

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class G7WarmupClockTest {

    @Test
    fun `resolveRemainingMs prefers remainingMs`() {
        val state = G7WarmupState(
            phase = G7WarmupState.Phase.WARMING,
            remainingMs = 12_000L,
            endsAtEpochMs = 9_999_999L,
        )
        assertEquals(12_000L, G7WarmupClock.resolveRemainingMs(state, nowMs = 0L))
    }

    @Test
    fun `resolveRemainingMs uses endsAt when remaining null`() {
        val state = G7WarmupState(
            phase = G7WarmupState.Phase.WARMING,
            remainingMs = null,
            endsAtEpochMs = 50_000L,
        )
        assertEquals(30_000L, G7WarmupClock.resolveRemainingMs(state, nowMs = 20_000L))
    }

    @Test
    fun `resolveRemainingMs returns null when no clock`() {
        val state = G7WarmupState(phase = G7WarmupState.Phase.IDLE)
        assertNull(G7WarmupClock.resolveRemainingMs(state, nowMs = 1L))
    }

    @Test
    fun `warmingFromStart uses default 30 min and READY when elapsed`() {
        val start = 1_000_000L
        val mid = G7WarmupClock.warmingFromStart(
            startEpochMs = start,
            nowMs = start + 10 * 60 * 1000L,
        )
        assertEquals(G7WarmupState.Phase.WARMING, mid.phase)
        assertEquals(20 * 60 * 1000L, mid.remainingMs)
        assertEquals(start + G7WarmupClock.DEFAULT_WARMUP_MS, mid.endsAtEpochMs)

        val done = G7WarmupClock.warmingFromStart(
            startEpochMs = start,
            nowMs = start + G7WarmupClock.DEFAULT_WARMUP_MS + 1L,
        )
        assertEquals(G7WarmupState.Phase.READY, done.phase)
        assertEquals(0L, done.remainingMs)
    }
}
