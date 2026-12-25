package app.aaps.plugins.dexcomg7.driver.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bytes of the calibration exchange, checked against xDrip's `CalibrateTxMessage` /
 * `CalibrateRxMessage`.
 *
 * Nothing here sends anything. A value outside 40..400 produces no packet.
 */
class G7CalibrateMessageTest {

    private fun hex(bytes: ByteArray): String = bytes.toHexString()

    @Test
    fun `the packet is opcode and glucose and sensor time in little endian without a CRC`() {
        val packet = G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = 0x01020304)!!

        assertEquals(7, packet.size)
        assertEquals("34960004030201", hex(packet))
    }

    @Test
    fun `a value the sensor would refuse is never built`() {
        assertNull(G7CalibrateTx.build(glucoseMgdl = 39, dexTimeSeconds = 1000))
        assertNull(G7CalibrateTx.build(glucoseMgdl = 401, dexTimeSeconds = 1000))
        assertNull(G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = -1))
        assertNotNull(G7CalibrateTx.build(glucoseMgdl = 40, dexTimeSeconds = 1000))
        assertNotNull(G7CalibrateTx.build(glucoseMgdl = 400, dexTimeSeconds = 1000))
    }

    @Test
    fun `the field case of sensor 60 and blood 150 builds cleanly`() {
        val packet = G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = 123_456)

        assertNotNull(packet)
        assertEquals(G7CalibrateTx.PACKET_LENGTH, packet!!.size)
    }

    private fun reply(result: Int): ByteArray {
        val packet = byteArrayOf(G7CalibrateRx.OPCODE, 0x00, result.toByte(), 0, 0)
        val crc = G7FastCrc16.calculate(packet, G7CalibrateRx.PACKET_LENGTH - 2)
        packet[3] = crc[0]
        packet[4] = crc[1]
        return packet
    }

    @Test
    fun `the three accepted answers are read as accepted`() {
        assertTrue(G7CalibrateRx.parse(reply(G7CalibrateRx.OK))!!.accepted())
        assertTrue(G7CalibrateRx.parse(reply(G7CalibrateRx.DUPLICATE))!!.accepted())
        val second = G7CalibrateRx.parse(reply(G7CalibrateRx.SECOND_NEEDED))!!
        assertTrue(second.accepted())
        assertTrue(second.wantsSecondCalibration())
    }

    @Test
    fun `a refusal is a refusal and says why`() {
        val rejected = G7CalibrateRx.parse(reply(G7CalibrateRx.REJECTED))!!
        assertFalse(rejected.accepted())
        assertEquals("Rejected", rejected.message())
        assertEquals("Not ready to calibrate", G7CalibrateRx.parse(reply(G7CalibrateRx.NOT_READY))!!.message())
        assertFalse(G7CalibrateRx.parse(reply(G7CalibrateRx.STOPPED))!!.accepted())
    }

    @Test
    fun `a packet that is not a calibration answer is not read as one`() {
        assertNull(G7CalibrateRx.parse(byteArrayOf(0x4e, 0x00, 0x00, 0x00, 0x00)))
        assertNull(G7CalibrateRx.parse(byteArrayOf(G7CalibrateRx.OPCODE, 0x00, 0x00)))
        val broken = reply(G7CalibrateRx.OK)
        broken[4] = (broken[4] + 1).toByte()
        assertNull(G7CalibrateRx.parse(broken))
    }
}
