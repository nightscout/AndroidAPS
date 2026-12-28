package app.aaps.plugins.dexcomg7.driver.parse

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a G7 / Dexcom ONE+ answers to a calibration: the opcode 0x34 again, then a status where 1
 * means the value was taken. Read as in AAPS PR 5397 (`G7CalibrateRxMessage`).
 */
class G7CalibrateEchoTest {

    private fun bytes(vararg values: Int): ByteArray = values.map { it.toByte() }.toByteArray()

    @Test
    fun `the ONE+ echo is decoded instead of being dropped`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00))!!

        assertTrue(parsed.valid)
        assertEquals(G7CalibrateRx.Form.Echo, parsed.form)
        assertEquals("34000100", parsed.rawHex)
    }

    @Test
    fun `echo status 1 is an acceptance`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00))!!

        assertTrue(parsed.accepted())
        assertEquals(G7CalibrateRx.Outcome.ACCEPTED, parsed.outcome())
    }

    @Test
    fun `any other echo status is a refusal`() {
        for (status in listOf(bytes(0x34, 0x00, 0x00, 0x00), bytes(0x34, 0x00, 0x02, 0x00), bytes(0x34, 0x00, 0x01, 0x01))) {
            val parsed = G7CalibrateRx.parse(status)!!

            assertFalse(parsed.accepted())
            assertFalse(parsed.wantsSecondCalibration())
            assertEquals(G7CalibrateRx.Outcome.REFUSED, parsed.outcome())
        }
    }

    @Test
    fun `a longer echo is still read`() {
        assertTrue(G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01, 0x00, 0x00))!!.accepted())
    }

    @Test
    fun `an echo carries its raw bytes into the message so a field report has them`() {
        val parsed = G7CalibrateRx.parse(bytes(0x34, 0x00, 0x02, 0x00))!!

        assertContains(parsed.message(), "34000200")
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

        assertEquals(G7CalibrateRx.Form.Status, parsed.form)
        assertTrue(parsed.accepted())
        assertEquals(G7CalibrateRx.Outcome.ACCEPTED, parsed.outcome())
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

        assertEquals(G7CalibrateRx.Outcome.REFUSED, parsed.outcome())
        assertEquals("Not ready to calibrate", parsed.message())
    }

    @Test
    fun `a packet that is neither shape is still refused`() {
        assertNull(G7CalibrateRx.parse(bytes(0x4e, 0x00, 0x01, 0x00)))
        assertNull(G7CalibrateRx.parse(bytes(0x35, 0x00, 0x00, 0xff, 0xff)))
        assertNull(G7CalibrateRx.parse(bytes(0x34, 0x00, 0x01)))
    }
}
