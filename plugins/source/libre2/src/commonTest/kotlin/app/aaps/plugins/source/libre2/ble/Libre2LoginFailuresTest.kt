package app.aaps.plugins.source.libre2.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class Libre2LoginFailuresTest {

    private fun refusedUntilLost(generation: Int): Int {
        val logins = Libre2LoginFailures(generation)
        var count = 0
        while (!logins.pairingLost) {
            logins.onRefused()
            count++
        }
        return count
    }

    @Test
    fun aLibre2LosesThePairingAfterTwoRefusals() {
        assertEquals(2, refusedUntilLost(generation = 1))
    }

    @Test
    fun aGen2SensorNeedsMore() {
        assertEquals(Libre2LoginFailures.GEN2_LIMIT, refusedUntilLost(generation = 2))
    }

    @Test
    fun anAcceptedLoginStartsTheCountAgain() {
        val logins = Libre2LoginFailures(generation = 2)
        repeat(Libre2LoginFailures.GEN2_LIMIT - 1) { logins.onRefused() }
        logins.onAccepted()
        logins.onRefused()
        assertFalse(logins.pairingLost)
        assertEquals(1, logins.count)
    }
}
