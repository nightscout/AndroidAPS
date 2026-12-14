package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The ongoing notification during RECONNECTING. The wait between two readings is normal and must
 * not post a notification after every reading; a missed reading, a stale sensor or an error must.
 */
class DexcomG7ReconnectNoticeTest {

    private val now = 1_800_000_000_000L

    private fun reconnecting(
        message: String?,
        silenceMinutes: Long? = null,
        staleMac: Boolean = false,
        warmupEndsAt: Long? = null,
    ) = G7WarmupState(
        phase = G7WarmupState.Phase.RECONNECTING,
        endsAtEpochMs = warmupEndsAt,
        message = message,
        advSilenceMinutes = silenceMinutes,
        staleMacSuspected = staleMac,
    )

    // A sensor with a problem has the phase of a warm-up, and the notification said "Sensor warming up".
    @Test
    fun `a problem the sensor reports takes the place of the warm-up and of the normal wait`() {
        fun shows(phase: G7WarmupState.Phase, notice: DexcomG7ReconnectNotice? = null) =
            DexcomG7ReconnectNotice.showsSensorProblem(phase, notice)

        assertThat(shows(G7WarmupState.Phase.WARMING)).isTrue()
        assertThat(shows(G7WarmupState.Phase.FAILED)).isTrue()
        // Between two rounds, also where nothing would be shown: the problem holds until the next round.
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.HIDE)).isTrue()
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.WARMUP_COUNTDOWN)).isTrue()
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.RECONNECTING)).isTrue()
        // What the phone knows about the link comes first.
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.BLUETOOTH_OFF)).isFalse()
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.NO_SIGNAL)).isFalse()
        assertThat(shows(G7WarmupState.Phase.RECONNECTING, DexcomG7ReconnectNotice.STALE_MAC)).isFalse()
        assertThat(shows(G7WarmupState.Phase.PAIRING)).isFalse()
        assertThat(shows(G7WarmupState.Phase.CONNECTING)).isFalse()
    }

    @Test
    fun `the wait between two readings shows nothing`() {
        for (minutes in 0L..5L) {
            assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", minutes), now))
                .isEqualTo(DexcomG7ReconnectNotice.HIDE)
        }
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("egv_loop_exit"), now)).isEqualTo(DexcomG7ReconnectNotice.HIDE)
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_next_adv"), now)).isEqualTo(DexcomG7ReconnectNotice.HIDE)
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("connect_attempt_1"), now)).isEqualTo(DexcomG7ReconnectNotice.HIDE)
    }

    @Test
    fun `a missed reading says there is no signal`() {
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", 6L), now))
            .isEqualTo(DexcomG7ReconnectNotice.NO_SIGNAL)
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", 25L), now))
            .isEqualTo(DexcomG7ReconnectNotice.NO_SIGNAL)
    }

    @Test
    fun `a stale sensor address is always shown`() {
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", 2L, staleMac = true), now))
            .isEqualTo(DexcomG7ReconnectNotice.STALE_MAC)
    }

    @Test
    fun `an error or a refusal pause is shown as reconnecting`() {
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("G7_GATT_STATUS_133"), now))
            .isEqualTo(DexcomG7ReconnectNotice.RECONNECTING)
        assertThat(DexcomG7ReconnectNotice.of(reconnecting(G7AuthRefusalPolicy.MESSAGE_PAUSED), now))
            .isEqualTo(DexcomG7ReconnectNotice.RECONNECTING)
    }

    @Test
    fun `with the phone's Bluetooth off it says so, not no signal or wrong sensor`() {
        fun off(state: G7WarmupState) = DexcomG7ReconnectNotice.of(state, now, bluetoothOff = true)

        assertThat(off(reconnecting("waiting_for_adv", 2L, staleMac = true))).isEqualTo(DexcomG7ReconnectNotice.BLUETOOTH_OFF)
        assertThat(off(reconnecting("waiting_for_adv", 6L))).isEqualTo(DexcomG7ReconnectNotice.BLUETOOTH_OFF)
        assertThat(off(reconnecting("G7_GATT_STATUS_133"))).isEqualTo(DexcomG7ReconnectNotice.BLUETOOTH_OFF)
        // Not sooner than the other notices: the wait between two readings stays hidden.
        assertThat(off(reconnecting("waiting_for_adv", 3L))).isEqualTo(DexcomG7ReconnectNotice.HIDE)
    }

    @Test
    fun `a tap opens the warm-up page only while there is a warm-up to show`() {
        fun state(phase: G7WarmupState.Phase, warmupEndsAt: Long? = null) = G7WarmupState(phase = phase, endsAtEpochMs = warmupEndsAt)

        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(state(G7WarmupState.Phase.WARMING), now)).isTrue()
        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(state(G7WarmupState.Phase.PAIRING), now)).isTrue()
        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(state(G7WarmupState.Phase.FAILED), now)).isTrue()
        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(state(G7WarmupState.Phase.RECONNECTING, now + 60_000L), now)).isTrue()
        // A sensor past its warm-up that lost the signal or may be the wrong one: the status screen.
        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(reconnecting("waiting_for_adv", 9L, staleMac = true), now)).isFalse()
        assertThat(DexcomG7ReconnectNotice.opensWarmupPage(state(G7WarmupState.Phase.CONNECTING), now)).isFalse()
    }

    @Test
    fun `during warm-up the wait keeps the countdown`() {
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", 2L, warmupEndsAt = now + 10 * 60_000L), now))
            .isEqualTo(DexcomG7ReconnectNotice.WARMUP_COUNTDOWN)
        // An end in the past is no warm-up any more.
        assertThat(DexcomG7ReconnectNotice.of(reconnecting("waiting_for_adv", 2L, warmupEndsAt = now - 1L), now))
            .isEqualTo(DexcomG7ReconnectNotice.HIDE)
    }
}
