package app.aaps.plugins.dexcomg7.driver.parse

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * What a G7 / Dexcom ONE+ answers to a calibration: the opcode 0x34 again, then a status where 1
 * means the value was taken. Read as in AAPS PR 5397 (`G7CalibrateRxMessage`).
 */
class G7CalibrateEchoTest {

    private fun bytes(vararg values: Int): ByteArray = values.map { it.toByte() }.toByteArray()

    @Test
    fun `the ONE+ echo is decoded instead of being dropped`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00))!!

        assertThat(parsed.valid).isTrue()
        assertThat(parsed.form).isEqualTo(G7CalibrateRx.Form.Echo)
        assertThat(parsed.rawHex).isEqualTo("34000100")
    }

    @Test
    fun `echo status 1 is an acceptance`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00))!!

        assertThat(parsed.accepted()).isTrue()
        assertThat(parsed.outcome()).isEqualTo(G7CalibrateRx.Outcome.ACCEPTED)
    }

    @Test
    fun `any other echo status is a refusal`() {
        for (status in listOf(bytes(0x34, 0x00, 0x00, 0x00), bytes(0x34, 0x00, 0x02, 0x00), bytes(0x34, 0x00, 0x01, 0x01))) {
            val parsed = G7CalibrateRx.parse(status)!!

            assertThat(parsed.accepted()).isFalse()
            assertThat(parsed.wantsSecondCalibration()).isFalse()
            assertThat(parsed.outcome()).isEqualTo(G7CalibrateRx.Outcome.REFUSED)
        }
    }

    @Test
    fun `a longer echo is still read`() {
        assertThat(G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00, 0x00))!!.accepted()).isTrue()
    }

    @Test
    fun `an echo carries its raw bytes into the message, so a field report has them`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x02, 0x00))!!

        assertThat(parsed.message()).contains("34000200")
    }

    @Test
    fun `the G5 style answer still decodes and still says yes or no`() {
        val ok = ByteArray(5).also {
            it[0] = G7CalibrateRx.OPCODE
            it[1] = 0x00
            it[2] = G7CalibrateRx.OK.toByte()
            val crc = G7FastCrc16.calculate(it, 3)
            it[3] = crc[0]
            it[4] = crc[1]
        }
        val parsed = G7CalibrateRx.parse(ok)!!

        assertThat(parsed.form).isEqualTo(G7CalibrateRx.Form.Status)
        assertThat(parsed.accepted()).isTrue()
        assertThat(parsed.outcome()).isEqualTo(G7CalibrateRx.Outcome.ACCEPTED)
    }

    @Test
    fun `a refusal stays a refusal and not an unknown`() {
        val refused = ByteArray(5).also {
            it[0] = G7CalibrateRx.OPCODE
            it[1] = 0x00
            it[2] = G7CalibrateRx.NOT_READY.toByte()
            val crc = G7FastCrc16.calculate(it, 3)
            it[3] = crc[0]
            it[4] = crc[1]
        }
        val parsed = G7CalibrateRx.parse(refused)!!

        assertThat(parsed.outcome()).isEqualTo(G7CalibrateRx.Outcome.REFUSED)
        assertThat(parsed.message()).isEqualTo("Not ready to calibrate")
    }

    @Test
    fun `a packet that is neither shape is still refused`() {
        assertThat(G7CalibrateRx.parse(bytes(0x4e, 0x00, 0x01, 0x00))).isNull()
        assertThat(G7CalibrateRx.parse(bytes(0x35, 0x00, 0x00, 0xff, 0xff))).isNull()
        assertThat(G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01))).isNull()
    }
}
