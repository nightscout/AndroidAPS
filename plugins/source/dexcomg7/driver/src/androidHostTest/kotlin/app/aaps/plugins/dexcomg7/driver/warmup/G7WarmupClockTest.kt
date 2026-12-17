package app.aaps.plugins.dexcomg7.driver.warmup

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7WarmupClockTest {

    @Test
    fun `resolveRemainingMs prefers remainingMs`() {
        val state = G7WarmupState(
            phase = G7WarmupState.Phase.WARMING,
            remainingMs = 12_000L,
            endsAtEpochMs = 9_999_999L,
        )
        assertThat(G7WarmupClock.resolveRemainingMs(state, nowMs = 0L)).isEqualTo(12_000L)
    }

    @Test
    fun `resolveRemainingMs uses endsAt when remaining null`() {
        val state = G7WarmupState(
            phase = G7WarmupState.Phase.WARMING,
            remainingMs = null,
            endsAtEpochMs = 50_000L,
        )
        assertThat(G7WarmupClock.resolveRemainingMs(state, nowMs = 20_000L)).isEqualTo(30_000L)
    }

    @Test
    fun `resolveRemainingMs returns null when no clock`() {
        val state = G7WarmupState(phase = G7WarmupState.Phase.IDLE)
        assertThat(G7WarmupClock.resolveRemainingMs(state, nowMs = 1L)).isNull()
    }

    @Test
    fun `warmingFromStart uses default 30 min and READY when elapsed`() {
        val start = 1_000_000L
        val mid = G7WarmupClock.warmingFromStart(
            startEpochMs = start,
            nowMs = start + 10 * 60 * 1000L,
        )
        assertThat(mid.phase).isEqualTo(G7WarmupState.Phase.WARMING)
        assertThat(mid.remainingMs).isEqualTo(20 * 60 * 1000L)
        assertThat(mid.endsAtEpochMs).isEqualTo(start + G7WarmupClock.DEFAULT_WARMUP_MS)

        val done = G7WarmupClock.warmingFromStart(
            startEpochMs = start,
            nowMs = start + G7WarmupClock.DEFAULT_WARMUP_MS + 1L,
        )
        assertThat(done.phase).isEqualTo(G7WarmupState.Phase.READY)
        assertThat(done.remainingMs).isEqualTo(0L)
    }
}
