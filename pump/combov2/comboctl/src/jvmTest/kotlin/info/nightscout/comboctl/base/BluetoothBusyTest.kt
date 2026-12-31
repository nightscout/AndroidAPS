package info.nightscout.comboctl.base

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The times are from the logs of #5767, #5496 and a real Combo, without the pause of 0.6 s between two attempts. */
class BluetoothBusyTest {

    private fun busy(vararg millis: Int) = waitedForOtherConnections(millis.map { it.milliseconds })

    /** #5767: an app for headphones tried to connect again and again. */
    @Test
    fun attemptsThatWaitedForAnotherAppAreSeen() {
        assertTrue(busy(14_900, 9_700, 9_700, 9_700, 9_700))
        assertTrue(busy(14_900, 14_800, 14_800, 5_100, 5_000))
    }

    /** A pump that is out of range or does not answer yet. This is what happens before many good connections. */
    @Test
    fun aPumpThatDoesNotAnswerIsNoBusyBluetooth() {
        assertFalse(busy(5_150, 5_140, 5_160, 5_150, 5_150))
        assertFalse(busy(200, 100, 150, 100, 100))
    }

    @Test
    fun oneSlowAttemptIsNotEnough() {
        assertFalse(busy(10_200, 5_150, 5_140, 5_160, 5_150))
    }

    /** #5496: the pump took the connection and then did not go on for 60 s. That is no other app. */
    @Test
    fun anAttemptThatStallsIsNoBusyBluetooth() {
        assertFalse(waitedForOtherConnections(List(5) { 60.seconds }))
        // The driver stopped them.
        assertFalse(waitedForOtherConnections(List(5) { Duration.INFINITE }))
    }

    @Test
    fun noAttemptIsNoBusyBluetooth() {
        assertFalse(busy())
    }
}
