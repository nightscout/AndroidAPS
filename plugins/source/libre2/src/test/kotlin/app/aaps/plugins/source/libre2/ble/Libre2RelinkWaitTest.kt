package app.aaps.plugins.source.libre2.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2RelinkWaitTest {

    private var now = 1_000_000L
    private val wait = Libre2RelinkWait { now }

    @Test
    fun noWaitAtTheStart() {
        assertThat(wait.waitMs()).isEqualTo(0L)
    }

    @Test
    fun anOwnCloseOfALinkThatWasUpWaitsFiveSeconds() {
        wait.onLinkUp()
        wait.onOwnClose()
        assertThat(wait.waitMs()).isEqualTo(Libre2RelinkWait.RELINK_DELAY_MS)
        now += 2_000
        assertThat(wait.waitMs()).isEqualTo(3_000L)
        now += 3_000
        assertThat(wait.waitMs()).isEqualTo(0L)
    }

    @Test
    fun aDropTheSensorReportsNeedsNoWait() {
        wait.onLinkUp()
        wait.onLinkDown()
        assertThat(wait.waitMs()).isEqualTo(0L)
    }

    @Test
    fun anOwnCloseBeforeTheLinkWasUpNeedsNoWait() {
        wait.onOwnClose()
        assertThat(wait.waitMs()).isEqualTo(0L)
    }

    @Test
    fun theSecondCloseOfTheSameLinkDoesNotMoveTheWait() {
        wait.onLinkUp()
        wait.onOwnClose()
        now += 4_000
        // dropConnection and then the watchdog, or stopInternal, for a link that is already closed.
        wait.onOwnClose()
        assertThat(wait.waitMs()).isEqualTo(1_000L)
    }
}
