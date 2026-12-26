package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class G7SessionStartMessageTest {

    @Test
    fun sessionStartTx_lengthAndCrc() {
        val packet = G7SessionStartTx.build(
            dexTimeSeconds = 100,
            startTimeEpochMs = 1_700_000_000_000L,
        )
        assertEquals(G7SessionStartTx.PACKET_LENGTH, packet.size)
        assertEquals(G7SessionStartTx.OPCODE, packet[0])
        assertTrue(G7FastCrc16.check(packet))
        val buf = LittleEndianBytes(packet)
        buf.get()
        assertEquals(100, buf.int)
        assertEquals(1_700_000_000, buf.int)
    }

    @Test
    fun sessionStartRx_parsesOkay() {
        val body = LittleEndianBytes(ByteArray(17))
        body.put(G7SessionStartRx.OPCODE)
        body.put(0x00) // status
        body.put(0x01) // info OK
        body.putInt(10)
        body.putInt(20)
        body.putInt(30)
        val packet = body.array()
        val crc = G7FastCrc16.calculate(packet, 15)
        packet[15] = crc[0]
        packet[16] = crc[1]

        val rx = G7SessionStartRx.parse(packet)
        assertNotNull(rx)
        assertTrue(rx!!.isOkay())
        assertEquals(20, rx.sessionStartTime)
        assertEquals(30, rx.transmitterTime)
        assertEquals("OK", rx.message())
    }

    @Test
    fun sessionStartRx_alreadyStarted() {
        val body = LittleEndianBytes(ByteArray(17))
        body.put(G7SessionStartRx.OPCODE)
        body.put(0x00)
        body.put(0x02)
        body.putInt(1)
        body.putInt(2)
        body.putInt(3)
        val packet = body.array()
        val crc = G7FastCrc16.calculate(packet, 15)
        packet[15] = crc[0]
        packet[16] = crc[1]

        val rx = G7SessionStartRx.parse(packet)!!
        assertTrue(rx.isAlreadyStarted())
        assertFalse(rx.isOkay())
    }
}
