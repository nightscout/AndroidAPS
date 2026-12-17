package app.aaps.plugins.dexcomg7.driver.parse

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The bytes of the calibration exchange, checked against xDrip's `CalibrateTxMessage` /
 * `CalibrateRxMessage`.
 *
 * Nothing here sends anything. A value outside 40..400 produces no packet.
 */
class G7CalibrateMessageTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun `the packet is opcode, glucose and sensor time, little endian, without a CRC`() {
        val packet = G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = 0x01020304)!!

        assertThat(packet).hasLength(7)
        assertThat(hex(packet)).isEqualTo("34960004030201")
    }

    @Test
    fun `a value the sensor would refuse is never built`() {
        assertThat(G7CalibrateTx.build(glucoseMgdl = 39, dexTimeSeconds = 1000)).isNull()
        assertThat(G7CalibrateTx.build(glucoseMgdl = 401, dexTimeSeconds = 1000)).isNull()
        assertThat(G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = -1)).isNull()
        assertThat(G7CalibrateTx.build(glucoseMgdl = 40, dexTimeSeconds = 1000)).isNotNull()
        assertThat(G7CalibrateTx.build(glucoseMgdl = 400, dexTimeSeconds = 1000)).isNotNull()
    }

    @Test
    fun `the field case, sensor 60 and blood 150, builds cleanly`() {
        val packet = G7CalibrateTx.build(glucoseMgdl = 150, dexTimeSeconds = 123_456)

        assertThat(packet).isNotNull()
        assertThat(packet!!).hasLength(G7CalibrateTx.PACKET_LENGTH)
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
        assertThat(G7CalibrateRx.parse(reply(G7CalibrateRx.OK))!!.accepted()).isTrue()
        assertThat(G7CalibrateRx.parse(reply(G7CalibrateRx.DUPLICATE))!!.accepted()).isTrue()
        val second = G7CalibrateRx.parse(reply(G7CalibrateRx.SECOND_NEEDED))!!
        assertThat(second.accepted()).isTrue()
        assertThat(second.wantsSecondCalibration()).isTrue()
    }

    @Test
    fun `a refusal is a refusal, and says why`() {
        val rejected = G7CalibrateRx.parse(reply(G7CalibrateRx.REJECTED))!!
        assertThat(rejected.accepted()).isFalse()
        assertThat(rejected.message()).isEqualTo("Rejected")
        assertThat(G7CalibrateRx.parse(reply(G7CalibrateRx.NOT_READY))!!.message())
            .isEqualTo("Not ready to calibrate")
        assertThat(G7CalibrateRx.parse(reply(G7CalibrateRx.STOPPED))!!.accepted()).isFalse()
    }

    @Test
    fun `a packet that is not a calibration answer is not read as one`() {
        assertThat(G7CalibrateRx.parse(byteArrayOf(0x4e, 0x00, 0x00, 0x00, 0x00))).isNull()
        assertThat(G7CalibrateRx.parse(byteArrayOf(G7CalibrateRx.OPCODE, 0x00, 0x00))).isNull()
        val broken = reply(G7CalibrateRx.OK)
        broken[4] = (broken[4] + 1).toByte()
        assertThat(G7CalibrateRx.parse(broken)).isNull()
    }
}
