package app.aaps.plugins.source.libre2.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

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
        assertThat(refusedUntilLost(generation = 1)).isEqualTo(2)
    }

    @Test
    fun aGen2SensorNeedsMore() {
        assertThat(refusedUntilLost(generation = 2)).isEqualTo(Libre2LoginFailures.GEN2_LIMIT)
    }

    @Test
    fun anAcceptedLoginStartsTheCountAgain() {
        val logins = Libre2LoginFailures(generation = 2)
        repeat(Libre2LoginFailures.GEN2_LIMIT - 1) { logins.onRefused() }
        logins.onAccepted()
        logins.onRefused()
        assertThat(logins.pairingLost).isFalse()
        assertThat(logins.count).isEqualTo(1)
    }
}
