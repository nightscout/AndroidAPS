package info.nightscout.comboctl.base

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The search for a new pump ended much too early on some phones (#5496). */
class DiscoveryEndTest {

    private val end = DiscoveryEnd(5.minutes)

    @Test
    fun aSearchThatTheUserDoesNotAllowEndsAfterItsTime() {
        assertEquals(5.minutes, end.endsAt)
    }

    @Test
    fun theTimeStartsWhenTheUserAllowsTheSearch() {
        end.onScanMode(discoverable = true, now = 20.seconds)

        assertEquals(5.minutes + 20.seconds, end.endsAt)
    }

    @Test
    fun aChangeBeforeTheUserAllowsTheSearchDoesNotEndIt() {
        end.onScanMode(discoverable = false, now = 1.seconds)

        assertEquals(5.minutes, end.endsAt)
    }

    @Test
    fun aShortBreakDoesNotEndTheSearch() {
        end.onScanMode(discoverable = true, now = 3.seconds)
        end.onScanMode(discoverable = false, now = 10.seconds)
        assertEquals(15.seconds, end.endsAt)

        end.onScanMode(discoverable = true, now = 12.seconds)

        assertEquals(5.minutes + 3.seconds, end.endsAt)
    }

    @Test
    fun aPhoneThatStaysHiddenEndsTheSearch() {
        end.onScanMode(discoverable = true, now = 3.seconds)
        end.onScanMode(discoverable = false, now = 60.seconds)
        end.onScanMode(discoverable = false, now = 63.seconds)

        assertEquals(65.seconds, end.endsAt)
    }

    @Test
    fun aPumpThatWasSeenMayFinishItsBluetoothPairing() {
        end.onScanMode(discoverable = true, now = 3.seconds)
        end.onPumpSeen()
        end.onScanMode(discoverable = false, now = 60.seconds)

        assertEquals(5.minutes + 3.seconds, end.endsAt)
    }

    @Test
    fun theSearchNeverTakesLongerThanItsTime() {
        end.onScanMode(discoverable = true, now = 0.seconds)
        end.onScanMode(discoverable = false, now = 5.minutes)

        assertEquals(5.minutes, end.endsAt)
    }
}
