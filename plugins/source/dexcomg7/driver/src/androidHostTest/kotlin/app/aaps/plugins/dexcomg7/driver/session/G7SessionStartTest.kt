package app.aaps.plugins.dexcomg7.driver.session

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7SessionStartTest {

    @Test
    fun `accepts 4 digit pairing code`() {
        assertThat(G7SessionStart.isValidPairingCode("1234")).isTrue()
        assertThat(G7SessionStart.isValidPairingCode(" 5678 ")).isTrue()
        assertThat(G7SessionStart.validationError("1234")).isNull()
    }

    @Test
    fun `rejects non digit or wrong length`() {
        assertThat(G7SessionStart.isValidPairingCode("12")).isFalse()
        assertThat(G7SessionStart.isValidPairingCode("12345")).isFalse()
        assertThat(G7SessionStart.isValidPairingCode("12ab")).isFalse()
        assertThat(G7SessionStart.validationError("abcd")).isNotNull()
    }

    @Test
    fun `rejects reserved short pairing codes from xDrip list`() {
        assertThat(G7SessionStart.isValidPairingCode("0006")).isFalse()
        assertThat(G7SessionStart.isValidPairingCode("6666")).isFalse()
        assertThat(G7SessionStart.isValidPairingCode("9999")).isFalse()
        assertThat(G7SessionStart.validationError("0006")).contains("reserved")
    }
}
