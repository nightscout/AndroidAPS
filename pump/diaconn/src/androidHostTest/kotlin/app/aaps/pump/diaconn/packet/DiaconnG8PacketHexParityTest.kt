package app.aaps.pump.diaconn.packet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The hex of the log was written with String.format, which is JVM only. So this check stays on the JVM. */
class DiaconnG8PacketHexParityTest {

    @Test
    fun hexIsAsStringFormatWroteIt() {
        val every = ByteArray(256) { it.toByte() }

        assertEquals(every.joinToString("") { String.format("%02x ", it.toInt() and 0xff) }, DiaconnG8Packet.toHex(every))
        assertEquals(every.joinToString("") { String.format("%02x", it.toInt() and 0xff) }, DiaconnG8Packet.toNarrowHex(every))
        assertTrue(DiaconnG8Packet.toHex(ByteArray(0)).isEmpty())
    }
}
