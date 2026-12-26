package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class G7SessionStopMessageTest {

    @Test
    fun sessionStopTx_lengthAndCrc() {
        val packet = G7SessionStopTx.build(stopTimeDexSeconds = 12345)
        assertEquals(G7SessionStopTx.PACKET_LENGTH, packet.size)
        assertEquals(G7SessionStopTx.OPCODE, packet[0])
        assertTrue(G7FastCrc16.check(packet))
        val buf = LittleEndianBytes(packet)
        buf.get()
        assertEquals(12345, buf.int)
    }

    @Test
    fun sessionStopRx_parsesOkay() {
        val body = LittleEndianBytes(ByteArray(17))
        body.put(G7SessionStopRx.OPCODE)
        body.put(0x00) // status
        body.put(0x01) // received
        body.putInt(50) // stop
        body.putInt(10) // start
        body.putInt(60) // tx time
        val packet = body.array()
        val crc = G7FastCrc16.calculate(packet, 15)
        packet[15] = crc[0]
        packet[16] = crc[1]

        val rx = G7SessionStopRx.parse(packet)
        assertNotNull(rx)
        assertTrue(rx!!.isOkay())
        assertEquals(50, rx.sessionStopTime)
        assertEquals(60, rx.transmitterTime)
    }
}
