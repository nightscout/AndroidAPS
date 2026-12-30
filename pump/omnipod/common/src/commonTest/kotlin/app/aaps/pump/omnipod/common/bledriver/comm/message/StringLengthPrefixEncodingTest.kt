package app.aaps.pump.omnipod.common.bledriver.comm.message

import app.aaps.core.utils.toHex
import kotlin.test.Test
import kotlin.test.assertEquals

class StringLengthPrefixEncodingTest {

    private val p0Payload = ("50,30,3d,00,01,a5".replace(",", "")).hexToByteArray() // from logs
    private val p0Content = "a5".hexToByteArray()

    @Test fun testFormatKeysP0() {
        val payload = StringLengthPrefixEncoding.formatKeys(arrayOf("P0="), arrayOf(p0Content))
        assertEquals(payload.toHex(), p0Payload.toHex())
    }

    @Test fun testParseKeysP0() {
        val parsed = StringLengthPrefixEncoding.parseKeys(arrayOf("P0="), p0Payload)
        assertEquals(1, parsed.size)
        assertEquals(p0Content.toHex(), parsed[0].toHex())
    }
}
