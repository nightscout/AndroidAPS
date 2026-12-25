package app.aaps.plugins.source.libre2.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2LoginFailuresTest {

    private val logins = Libre2LoginFailures()

    private fun refusedUntilLost(): Int {
        var count = 0
        while (!logins.pairingLost) {
            logins.onRefused()
            count++
        }
        return count
    }

    @Test
    fun aLibre2LosesThePairingAfterTwoRefusals() {
        logins.reset(generation = 1)
        assertThat(refusedUntilLost()).isEqualTo(2)
    }

    @Test
    fun aGen2SensorNeedsMore() {
        logins.reset(generation = 2)
        assertThat(refusedUntilLost()).isEqualTo(Libre2LoginFailures.GEN2_LIMIT)
    }

    @Test
    fun anAcceptedLoginStartsTheCountAgain() {
        logins.reset(generation = 2)
        repeat(Libre2LoginFailures.GEN2_LIMIT - 1) { logins.onRefused() }
        logins.onAccepted()
        logins.onRefused()
        assertThat(logins.pairingLost).isFalse()
        assertThat(logins.count).isEqualTo(1)
    }
}
