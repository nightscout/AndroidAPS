package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Synthetic hex fixtures match upstream field layouts from
 * `EGlucoseRxMessage` / `EGlucoseRxMessage2` (pin 1e86d9a2a525…).
 * No captured device traffic claimed.
 */
class G7GlucoseParserTest {

    @Test
    fun `inRange bounds 20 to 600`() {
        assertFalse(G7GlucoseParser.inRange(19.9))
        assertTrue(G7GlucoseParser.inRange(20.0))
        assertTrue(G7GlucoseParser.inRange(600.0))
        assertFalse(G7GlucoseParser.inRange(600.1))
    }

    @Test
    fun `toSample drops out of range`() {
        assertNull(G7GlucoseParser.toSample(10.0, timestampMs = 1L))
        val ok = G7GlucoseParser.toSample(120.0, timestampMs = 2L, trendSlopeMgdlPerMin = 0.0, sequence = 7L)
        requireNotNull(ok)
        assertEquals(120.0, ok.mgdl)
        assertEquals(2L, ok.timestampMs)
        assertEquals(0.0, ok.trendSlopeMgdlPerMin)
        assertEquals(7L, ok.sequence)
    }

    @Test
    fun `parse EGV2 opcode 4e maps glucose age trend sequence`() {
        // Hex (LE): 4e | status | clock | seq | bogus | age | gluc | state | trend | pred
        // 4E 00 10 27 00 00 2A 00 00 00 1E 00 78 00 06 0C 00 00 00
        val packet = hex(
            "4E00" + // opcode + status
                "10270000" + // session clock 0x2710 = 10000s
                "2A00" + // sequence 42
                "0000" + // bogus
                "1E00" + // age 30s
                "7800" + // glucose 120
                "06" + // Ok
                "0C" + // trend +1.2 mg/dL/min
                "0000" + // predicted
                "00", // info (Message2 trailing; ignored)
        )
        val now = 1_700_000_000_000L
        val parsed = G7GlucoseParser.parseControlPacket(packet, nowMs = now)
        requireNotNull(parsed)
        assertEquals(0x4e, parsed.opcode)
        assertEquals(G7CalibrationState.Ok, parsed.calibration)
        assertEquals(30, parsed.ageSeconds)
        assertEquals(10_000, parsed.sessionAgeSeconds)
        val sample = requireNotNull(parsed.sample)
        assertEquals(120.0, sample.mgdl)
        assertEquals(now - 30_000L, sample.timestampMs)
        assertEquals(42L, sample.sequence)
        assertEquals(1.2, sample.trendSlopeMgdlPerMin)
        assertEquals(sample, G7GlucoseParser.parse(packet, now))
    }

    @Test
    fun `a display-only EGV2 value never becomes a sample`() {
        val packet = buildEgv2(flags = G7GlucoseParser.DISPLAY_ONLY_FLAG)
        val parsed = G7GlucoseParser.parseControlPacket(packet, nowMs = 1000L)
        requireNotNull(parsed)
        assertTrue(parsed.glucoseIsDisplayOnly)
        assertEquals(0x10, parsed.flags)
        assertNull(parsed.sample)
        assertFalse(parsed.usable)
        // The state is still read, so the session still counts as alive.
        assertEquals(G7CalibrationState.Ok, parsed.calibration)
    }

    @Test
    fun `the top bits of the glucose field are not the display-only flag on a G7`() {
        // xDrip's G6 reading of the flag. On a G7 these bits are 0 and the flag is byte 18.
        val packet = buildEgv2(glucoseMasked = 0x1078)
        val parsed = requireNotNull(G7GlucoseParser.parseControlPacket(packet, nowMs = 1000L))
        assertFalse(parsed.glucoseIsDisplayOnly)
        assertEquals(120.0, parsed.sample?.mgdl)
    }

    @Test
    fun `an invalid trend gives a sample without a slope`() {
        val packet = buildEgv2(trend = G7GlucoseParser.TREND_INVALID)
        val parsed = requireNotNull(G7GlucoseParser.parseControlPacket(packet, nowMs = 1000L))
        assertNull(parsed.sample?.trendSlopeMgdlPerMin)
    }

    @Test
    fun `parse EGV2 warming up yields no sample`() {
        val packet = buildEgv2(state = G7CalibrationState.WarmingUp.value)
        val parsed = G7GlucoseParser.parseControlPacket(packet, nowMs = 1000L)
        requireNotNull(parsed)
        assertEquals(G7CalibrationState.WarmingUp, parsed.calibration)
        assertNull(parsed.sample)
        assertFalse(parsed.usable)
    }

    @Test
    fun `parse EGV2 rejects glucose outside 20-600`() {
        val low = buildEgv2(glucoseMasked = 15)
        assertNull(G7GlucoseParser.parse(low, nowMs = 1000L))
        val high = buildEgv2(glucoseMasked = 601)
        assertNull(G7GlucoseParser.parse(high, nowMs = 1000L))
    }

    @Test
    fun `parse EGV1 opcode 4f with CRC`() {
        // 14 payload bytes through trend + 2 CRC (predicted omitted; remaining unused).
        val body = hex(
            "4F" + // opcode
                "00" + // status
                "07000000" + // sequence 7
                "00000000" + // tx timestamp
                "6400" + // glucose 100
                "06" + // Ok
                "00", // trend flat
        )
        val packet = appendCrc(body)
        assertEquals(16, packet.size)
        assertTrue(G7FastCrc16.check(packet))

        val now = 5_000L
        val parsed = G7GlucoseParser.parseControlPacket(packet, nowMs = now)
        requireNotNull(parsed)
        assertEquals(0x4f, parsed.opcode)
        val sample = requireNotNull(parsed.sample)
        assertEquals(100.0, sample.mgdl)
        assertEquals(now, sample.timestampMs)
        assertEquals(7L, sample.sequence)
        assertEquals(0.0, sample.trendSlopeMgdlPerMin)
    }

    @Test
    fun `parse EGV1 rejects bad CRC`() {
        val body = hex("4F00070000000000000064000600")
        val packet = appendCrc(body)
        packet[packet.lastIndex] = (packet[packet.lastIndex].toInt() xor 0xff).toByte()
        assertNull(G7GlucoseParser.parseControlPacket(packet, nowMs = 1L))
    }

    @Test
    fun `parse rejects unknown opcode and short packets`() {
        assertNull(G7GlucoseParser.parseControlPacket(byteArrayOf(0x01), nowMs = 1L))
        assertNull(G7GlucoseParser.parseControlPacket(ByteArray(10) { 0x4e }, nowMs = 1L))
    }

    @Test
    fun `negative trend rate`() {
        val packet = buildEgv2(trend = -5) // -0.5 mg/dL/min
        val sample = G7GlucoseParser.parse(packet, nowMs = 10_000L)
        requireNotNull(sample)
        assertEquals(-0.5, sample.trendSlopeMgdlPerMin)
    }

    private fun buildEgv2(
        glucoseMasked: Int = 120,
        sequence: Int = 1,
        age: Int = 5,
        state: Int = G7CalibrationState.Ok.value,
        trend: Int = 0,
        sessionAge: Int = 1000,
        status: Int = 0,
        flags: Int = 0,
    ): ByteArray {
        val buf = LittleEndianBytes(ByteArray(19))
        buf.put(0x4e.toByte())
        buf.put(status.toByte())
        buf.putInt(sessionAge)
        buf.putShort(sequence.toShort())
        buf.putShort(0) // bogus
        buf.putShort(age.toShort())
        buf.putShort(glucoseMasked.toShort())
        buf.put(state.toByte())
        buf.put(trend.toByte())
        buf.putShort(0) // predicted
        buf.put(flags.toByte())
        return buf.array()
    }

    private fun appendCrc(body: ByteArray): ByteArray {
        val crc = G7FastCrc16.calculate(body, body.size)
        return body + crc
    }

    private fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "").replace("-", "")
        require(clean.length % 2 == 0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
