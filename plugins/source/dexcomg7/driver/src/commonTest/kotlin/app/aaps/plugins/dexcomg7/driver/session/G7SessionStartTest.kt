package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7SessionStartTest {

    @Test
    fun `accepts 4 digit pairing code`() {
        assertTrue(G7SessionStart.isValidPairingCode("1234"))
        assertTrue(G7SessionStart.isValidPairingCode(" 5678 "))
        assertNull(G7SessionStart.validationError("1234"))
    }

    @Test
    fun `rejects non digit or wrong length`() {
        assertFalse(G7SessionStart.isValidPairingCode("12"))
        assertFalse(G7SessionStart.isValidPairingCode("12345"))
        assertFalse(G7SessionStart.isValidPairingCode("12ab"))
        assertNotNull(G7SessionStart.validationError("abcd"))
    }

    /** No list of refused codes: the codes in use can change, and only the sensor knows its own. */
    @Test
    fun `any 4 digits are a code`() {
        for (code in 0..9999) assertTrue(G7SessionStart.isValidPairingCode(code.toString().padStart(4, '0')))
    }
}
