package app.aaps.plugins.dexcomg7.compose

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DexcomG7WarmupCountdownTest {

    // Built from the driver state and mapped, so the test still covers the real driver phases.
    private fun warming(remainingMs: Long? = null, endsAtEpochMs: Long? = null) =
        G7WarmupState(
            phase = G7WarmupState.Phase.WARMING,
            remainingMs = remainingMs,
            endsAtEpochMs = endsAtEpochMs,
        ).toCgmWarmupInfo()

    // ---- formatMmSs ----

    @Test
    fun `formatMmSs formats minutes and zero-padded seconds`() {
        assertThat(DexcomG7WarmupCountdown.formatMmSs(28L * 60_000L + 14_000L)).isEqualTo("28:14")
        assertThat(DexcomG7WarmupCountdown.formatMmSs(5_000L)).isEqualTo("0:05")
        assertThat(DexcomG7WarmupCountdown.formatMmSs(60_000L)).isEqualTo("1:00")
    }

    @Test
    fun `formatMmSs clamps negative to zero`() {
        assertThat(DexcomG7WarmupCountdown.formatMmSs(-5_000L)).isEqualTo("0:00")
    }

    // ---- resolveRemainingMs (priority: remainingMs > endsAt > localFallback) ----

    @Test
    fun `resolveRemainingMs prefers protocol remainingMs over everything`() {
        val out = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = warming(remainingMs = 90_000L, endsAtEpochMs = 1_000L),
            nowEpochMs = 10_000L,
            localFallbackEndsAtEpochMs = 999_999L,
        )
        assertThat(out).isEqualTo(90_000L)
    }

    @Test
    fun `resolveRemainingMs falls back to endsAt minus now when remaining is null`() {
        val out = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = warming(endsAtEpochMs = 100_000L),
            nowEpochMs = 40_000L,
            localFallbackEndsAtEpochMs = null,
        )
        assertThat(out).isEqualTo(60_000L)
    }

    @Test
    fun `resolveRemainingMs uses local fallback only when protocol values are null`() {
        val out = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = warming(),
            nowEpochMs = 40_000L,
            localFallbackEndsAtEpochMs = 100_000L,
        )
        assertThat(out).isEqualTo(60_000L)
    }

    @Test
    fun `resolveRemainingMs returns null when nothing is available`() {
        val out = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = warming(),
            nowEpochMs = 40_000L,
            localFallbackEndsAtEpochMs = null,
        )
        assertThat(out).isNull()
    }

    @Test
    fun `resolveRemainingMs coerces an elapsed endsAt to zero`() {
        val out = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = warming(endsAtEpochMs = 10_000L),
            nowEpochMs = 40_000L,
            localFallbackEndsAtEpochMs = null,
        )
        assertThat(out).isEqualTo(0L)
    }

    // ---- shouldStartLocalFallback ----

    @Test
    fun `shouldStartLocalFallback only when WARMING and both protocol values null`() {
        assertThat(DexcomG7WarmupCountdown.shouldStartLocalFallback(warming())).isTrue()
        assertThat(DexcomG7WarmupCountdown.shouldStartLocalFallback(warming(remainingMs = 1L))).isFalse()
        assertThat(DexcomG7WarmupCountdown.shouldStartLocalFallback(warming(endsAtEpochMs = 1L))).isFalse()
        assertThat(
            DexcomG7WarmupCountdown.shouldStartLocalFallback(
                G7WarmupState(phase = G7WarmupState.Phase.CONNECTING).toCgmWarmupInfo(),
            ),
        ).isFalse()
    }

    // ---- shouldClearLocalFallback / showsCountdown ----

    @Test
    fun `the local fallback survives a duty-cycle reconnect and is cleared only when warm-up ends`() {
        // Dropping the deadline on every CONNECTING / RECONNECTING blanked the countdown and then
        // restarted a fresh ~30 min timer on the next WARMING packet.
        listOf(
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        ).forEach { phase ->
            assertThat(DexcomG7WarmupCountdown.shouldClearLocalFallback(phase.toCgmWarmupPhase())).isFalse()
        }
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertThat(DexcomG7WarmupCountdown.shouldClearLocalFallback(phase.toCgmWarmupPhase())).isTrue()
        }
    }

    @Test
    fun `the countdown is shown while re-establishing the link but not once warm-up is over`() {
        listOf(
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        ).forEach { phase ->
            assertThat(DexcomG7WarmupCountdown.showsCountdown(phase.toCgmWarmupPhase())).isTrue()
        }
        assertThat(
            DexcomG7WarmupCountdown.showsCountdown(G7WarmupState.Phase.READY.toCgmWarmupPhase()),
        ).isFalse()
        assertThat(
            DexcomG7WarmupCountdown.showsCountdown(G7WarmupState.Phase.FAILED.toCgmWarmupPhase()),
        ).isFalse()
    }

    // ---- keepScreenOn (only until the sensor has answered) ----

    @Test
    fun `sensorAnswered is true for a sensor phase or a known end of the warm-up`() {
        fun answered(phase: G7WarmupState.Phase, endsAtEpochMs: Long? = null) =
            DexcomG7WarmupCountdown.sensorAnswered(
                G7WarmupState(phase = phase, endsAtEpochMs = endsAtEpochMs).toCgmWarmupInfo(),
            )

        assertThat(answered(G7WarmupState.Phase.WARMING)).isTrue()
        assertThat(answered(G7WarmupState.Phase.READY)).isTrue()
        // Between two radio windows of a warm-up that has already started.
        assertThat(answered(G7WarmupState.Phase.RECONNECTING, endsAtEpochMs = 1_000L)).isTrue()
        listOf(
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase -> assertThat(answered(phase)).isFalse() }
    }

    @Test
    fun `keepScreenOn holds only while the phone waits for the first answer`() {
        fun keepOn(phase: G7WarmupState.Phase, answered: Boolean) =
            DexcomG7WarmupCountdown.keepScreenOn(phase.toCgmWarmupPhase(), answered)

        listOf(
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        ).forEach { phase ->
            assertThat(keepOn(phase, answered = false)).isTrue()
            // The normal gap between two radio windows must not keep the screen on for half an hour.
            assertThat(keepOn(phase, answered = true)).isFalse()
        }
        listOf(
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase -> assertThat(keepOn(phase, answered = false)).isFalse() }
    }
}
