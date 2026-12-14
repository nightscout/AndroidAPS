package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import app.aaps.plugins.dexcomoneplus.session.OnePlusAuthRefusalPolicy
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The ongoing notification during RECONNECTING. The wait between two readings is normal and must
 * not post a notification after every reading; a missed reading, a stale sensor or an error must.
 */
class DexcomOnePlusReconnectNoticeTest {

    private val now = 1_800_000_000_000L

    private fun reconnecting(
        message: String?,
        silenceMinutes: Long? = null,
        staleMac: Boolean = false,
        warmupEndsAt: Long? = null,
    ) = OnePlusWarmupState(
        phase = OnePlusWarmupState.Phase.RECONNECTING,
        endsAtEpochMs = warmupEndsAt,
        message = message,
        advSilenceMinutes = silenceMinutes,
        staleMacSuspected = staleMac,
    )

    // A sensor with a problem has the phase of a warm-up, and the notification said "Sensor warming up".
    @Test
    fun `a problem the sensor reports takes the place of the warm-up and of the normal wait`() {
        fun shows(phase: OnePlusWarmupState.Phase, notice: DexcomOnePlusReconnectNotice? = null) =
            DexcomOnePlusReconnectNotice.showsSensorProblem(phase, notice)

        assertThat(shows(OnePlusWarmupState.Phase.WARMING)).isTrue()
        assertThat(shows(OnePlusWarmupState.Phase.FAILED)).isTrue()
        // Between two rounds, also where nothing would be shown: the problem holds until the next round.
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.HIDE)).isTrue()
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.WARMUP_COUNTDOWN)).isTrue()
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.RECONNECTING)).isTrue()
        // What the phone knows about the link comes first.
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.BLUETOOTH_OFF)).isFalse()
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.NO_SIGNAL)).isFalse()
        assertThat(shows(OnePlusWarmupState.Phase.RECONNECTING, DexcomOnePlusReconnectNotice.STALE_MAC)).isFalse()
        assertThat(shows(OnePlusWarmupState.Phase.PAIRING)).isFalse()
        assertThat(shows(OnePlusWarmupState.Phase.CONNECTING)).isFalse()
    }

    @Test
    fun `the wait between two readings shows nothing`() {
        for (minutes in 0L..5L) {
            assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", minutes), now))
                .isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
        }
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("egv_loop_exit"), now)).isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_next_adv"), now)).isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("connect_attempt_1"), now)).isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
    }

    @Test
    fun `a missed reading says there is no signal`() {
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", 6L), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.NO_SIGNAL)
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", 25L), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.NO_SIGNAL)
    }

    @Test
    fun `a stale sensor address is always shown`() {
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", 2L, staleMac = true), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.STALE_MAC)
    }

    @Test
    fun `an error or a refusal pause is shown as reconnecting`() {
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("ONEPLUS_GATT_STATUS_133"), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.RECONNECTING)
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting(OnePlusAuthRefusalPolicy.MESSAGE_PAUSED), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.RECONNECTING)
    }

    @Test
    fun `with the phone's Bluetooth off it says so, not no signal or wrong sensor`() {
        fun off(state: OnePlusWarmupState) = DexcomOnePlusReconnectNotice.of(state, now, bluetoothOff = true)

        assertThat(off(reconnecting("waiting_for_adv", 2L, staleMac = true))).isEqualTo(DexcomOnePlusReconnectNotice.BLUETOOTH_OFF)
        assertThat(off(reconnecting("waiting_for_adv", 6L))).isEqualTo(DexcomOnePlusReconnectNotice.BLUETOOTH_OFF)
        assertThat(off(reconnecting("ONEPLUS_GATT_STATUS_133"))).isEqualTo(DexcomOnePlusReconnectNotice.BLUETOOTH_OFF)
        // Not sooner than the other notices: the wait between two readings stays hidden.
        assertThat(off(reconnecting("waiting_for_adv", 3L))).isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
    }

    @Test
    fun `a tap opens the warm-up page only while there is a warm-up to show`() {
        fun state(phase: OnePlusWarmupState.Phase, warmupEndsAt: Long? = null) = OnePlusWarmupState(phase = phase, endsAtEpochMs = warmupEndsAt)

        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(state(OnePlusWarmupState.Phase.WARMING), now)).isTrue()
        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(state(OnePlusWarmupState.Phase.PAIRING), now)).isTrue()
        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(state(OnePlusWarmupState.Phase.FAILED), now)).isTrue()
        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(state(OnePlusWarmupState.Phase.RECONNECTING, now + 60_000L), now)).isTrue()
        // A sensor past its warm-up that lost the signal or may be the wrong one: the status screen.
        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(reconnecting("waiting_for_adv", 9L, staleMac = true), now)).isFalse()
        assertThat(DexcomOnePlusReconnectNotice.opensWarmupPage(state(OnePlusWarmupState.Phase.CONNECTING), now)).isFalse()
    }

    @Test
    fun `during warm-up the wait keeps the countdown`() {
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", 2L, warmupEndsAt = now + 10 * 60_000L), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.WARMUP_COUNTDOWN)
        // An end in the past is no warm-up any more.
        assertThat(DexcomOnePlusReconnectNotice.of(reconnecting("waiting_for_adv", 2L, warmupEndsAt = now - 1L), now))
            .isEqualTo(DexcomOnePlusReconnectNotice.HIDE)
    }
}
