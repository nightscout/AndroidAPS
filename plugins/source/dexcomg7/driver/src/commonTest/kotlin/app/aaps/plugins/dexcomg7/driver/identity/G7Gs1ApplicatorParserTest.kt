package app.aaps.plugins.dexcomg7.driver.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class G7Gs1ApplicatorParserTest {

    @Test
    fun bareFourDigitPin() {
        val id = G7Gs1ApplicatorParser.parse("1234")
        assertNotNull(id)
        assertEquals("1234", id!!.pin)
        assertNull(id.serial)
    }

    @Test
    fun gs1WithPinAndSerial() {
        // Synthetic GS1: 01(GTIN14) + 21(serial) + 240(pin)
        val raw = "\u001d010123456789012321ABCD12345678\u001d2401234"
        val id = G7Gs1ApplicatorParser.parse(raw)
        assertNotNull(id)
        assertEquals("1234", id!!.pin)
        assertEquals("ABCD12345678", id.serial)
        assertEquals("01234567890123", id.gtin)
    }

    @Test
    fun caretBracketGsNormalized() {
        val raw = "^]010123456789012321SERIALXYZ001^]2409876"
        val id = G7Gs1ApplicatorParser.parse(raw)
        assertNotNull(id)
        assertEquals("9876", id!!.pin)
        assertEquals("SERIALXYZ001", id.serial)
    }

    @Test
    fun extractPinTakesTrailingFourDigits() {
        assertEquals("1234", G7Gs1ApplicatorParser.extractPin("XX1234"))
        assertNull(G7Gs1ApplicatorParser.extractPin("12"))
    }
}
