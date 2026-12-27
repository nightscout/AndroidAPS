package app.aaps.plugins.source.libre2

import kotlin.test.Test
import kotlin.test.assertEquals

class Libre2SerialTest {

    // Expected value made with the getserial code from Juggluco serial.cpp.
    private val uid = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x9A.toByte(), 0xBC.toByte(), 0x07, 0xE0.toByte())

    @Test
    fun serialMatchesJuggluco() {
        assertEquals("E007-3QKE7HNJM28", Libre2Serial.full(3, uid))
        assertEquals("3QKE7HNJM28", Libre2Serial.short(3, uid))
    }

    @Test
    fun macAddressIsReversed() {
        val bytes = byteArrayOf(0x01, 0x02, 0x03, 0x0A, 0x0B, 0xFF.toByte())
        assertEquals("FF:0B:0A:03:02:01", Libre2Serial.macAddress(bytes))
    }
}
