package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7GlucoseParserEgvTest {

    @Test
    fun `parseEgv1 accepts CRC packet with Ok state`() {
        // opcode, status, sequence(4), timestamp(4), glucose(2), state, trend, predicted(2), crc(2)
        val buf = LittleEndianBytes(ByteArray(16))
        buf.put(0x4f.toByte())
        buf.put(0x00)
        buf.putInt(1)
        buf.putInt(100)
        buf.putShort(120) // glucose 120, not display-only
        buf.put(0x06) // Ok
        buf.put(0) // trend
        buf.putShort(0)
        val raw = buf.array()
        val crc = G7FastCrc16.calculate(raw, raw.size - 2)
        raw[raw.size - 2] = crc[0]
        raw[raw.size - 1] = crc[1]

        val parsed = G7GlucoseParser.parseControlPacket(raw)
        assertNotNull(parsed)
        assertEquals(G7CalibrationState.Ok, parsed!!.calibration)
        assertTrue(parsed.usable)
        assertEquals(120.0, parsed.sample!!.mgdl)
    }

    @Test
    fun `parseEgv2 warming up yields no sample but WarmingUp`() {
        val buf = LittleEndianBytes(ByteArray(19))
        buf.put(0x4e.toByte())
        buf.put(0x00) // status
        buf.putInt(600) // session age seconds (~10 min)
        buf.putShort(1) // sequence
        buf.putShort(0) // bogus
        buf.putShort(60) // age
        buf.putShort(100) // glucose while warming — not usable
        buf.put(0x02) // WarmingUp
        buf.put(0) // trend
        buf.putShort(0) // predicted
        buf.put(0) // info — need 19 bytes: 1+1+4+2+2+2+2+1+1+2+1 = 19

        val parsed = G7GlucoseParser.parseControlPacket(buf.array())
        assertNotNull(parsed)
        assertEquals(G7CalibrationState.WarmingUp, parsed!!.calibration)
        assertFalse(parsed.usable)
        assertNull(parsed.sample)
    }

    @Test
    fun `egv tx short and crc lengths`() {
        assertContentEquals(byteArrayOf(0x4e), G7EGlucoseTx.requestShort())
        val withCrc = G7EGlucoseTx.requestWithCrc()
        assertEquals(3, withCrc.size)
        assertEquals(0x4e.toByte(), withCrc[0])
        assertTrue(G7FastCrc16.check(withCrc))
    }
}
