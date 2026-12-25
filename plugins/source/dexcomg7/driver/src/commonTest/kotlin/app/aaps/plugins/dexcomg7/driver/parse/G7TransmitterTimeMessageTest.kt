package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7TransmitterTimeMessageTest {

    @Test
    fun transmitterTimeTx_lengthAndCrc() {
        val packet = G7TransmitterTimeTx.request()
        assertEquals(G7TransmitterTimeTx.PACKET_LENGTH, packet.size)
        assertEquals(G7TransmitterTimeTx.OPCODE, packet[0])
        assertTrue(G7FastCrc16.check(packet))
    }

    @Test
    fun transmitterTimeRx_sessionInProgress() {
        // Minimal 10-byte body + CRC padding to make FastCRC16.check pass over full packet.
        // Packet: op | status | current(4) | sessionStart(4) | crc(2) = 12 bytes common in Ob1.
        val body = LittleEndianBytes(ByteArray(12))
        body.put(G7TransmitterTimeRx.OPCODE)
        body.put(0x00) // status
        body.putInt(3600) // currentTime
        body.putInt(0) // sessionStart
        val packet = body.array()
        val crc = G7FastCrc16.calculate(packet, 10)
        packet[10] = crc[0]
        packet[11] = crc[1]

        val rx = G7TransmitterTimeRx.parse(packet)
        assertNotNull(rx)
        assertTrue(rx!!.sessionInProgress())
        assertEquals(3600L, rx.sessionAgeSeconds())
        assertEquals(3600, rx.currentTimeSeconds)
    }

    @Test
    fun transmitterTimeRx_notStarted() {
        val body = LittleEndianBytes(ByteArray(12))
        body.put(G7TransmitterTimeRx.OPCODE)
        body.put(0x00)
        body.putInt(100)
        body.putInt(-1) // INVALID_TIME
        val packet = body.array()
        val crc = G7FastCrc16.calculate(packet, 10)
        packet[10] = crc[0]
        packet[11] = crc[1]

        val rx = G7TransmitterTimeRx.parse(packet)!!
        assertFalse(rx.sessionInProgress())
        assertNull(rx.realSessionStartEpochMs())
    }
}
