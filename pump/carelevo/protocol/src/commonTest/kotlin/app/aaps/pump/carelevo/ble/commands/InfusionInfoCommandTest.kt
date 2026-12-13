package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Verifies [InfusionInfoCommand] decodes the 0x91 frame: running time, reservoir with the ×100
 * hundreds byte, basal/bolus totals, raw pumpState/mode.
 */
internal class InfusionInfoCommandTest {

    /** A 20-byte 0x91 frame from the given field bytes. */
    private fun frame(
        subId: Int = 0,
        runningHour: Int = 1, runningMin: Int = 30,
        insHundreds: Int = 2, insInt: Int = 5, insDec: Int = 50,
        basalInt: Int = 3, basalDec: Int = 25,
        bolusInt: Int = 1, bolusDec: Int = 75,
        pumpState: Int = 1, mode: Int = 1,
        setHour: Int = 0, setMin: Int = 0,
        curInt: Int = 0, curDec: Int = 0,
        realHour: Int = 0, realMin: Int = 0, realSec: Int = 10
    ): ByteArray = intArrayOf(
        0x91, subId, runningHour, runningMin, insHundreds, insInt, insDec,
        basalInt, basalDec, bolusInt, bolusDec, pumpState, mode,
        setHour, setMin, curInt, curDec, realHour, realMin, realSec
    ).map { it.toByte() }.toByteArray()

    @Test
    fun `encode is 0x31 plus inquiryType 0`() {
        assertEquals(listOf(0x31.toByte(), 0x00.toByte()), InfusionInfoCommand().encode().toList().toList())
    }

    @Test
    fun `decode maps running time reservoir totals and raw state`() {
        val r = InfusionInfoCommand().decode(frame())

        assertEquals(90, r.runningMinutes) // 1*60 + 30
        assertEquals(205.5, r.insulinRemaining) // 2*100 + 5 + 50/100
        assertEquals(3.25, r.infusedTotalBasalAmount)
        assertEquals(1.75, r.infusedTotalBolusAmount)
        assertEquals(1, r.pumpStateRaw)
        assertEquals(1, r.modeRaw)
        assertEquals(10, r.realInfusedTime) // (0*60 + 0)*60 + 10
    }

    @Test
    fun `decode reads high byte values as unsigned`() {
        // 200 U reservoir (2*100), mode byte 0xFF must decode to 255 (raw), not -1.
        val r = InfusionInfoCommand().decode(frame(insHundreds = 2, insInt = 0, insDec = 0, mode = 0xFF, pumpState = 0x80))
        assertEquals(200.0, r.insulinRemaining)
        assertEquals(255, r.modeRaw)
        assertEquals(128, r.pumpStateRaw)
    }

    @Test
    fun `decode throws on wrong opcode`() {
        val bad = frame().also { it[0] = 0x92.toByte() }
        assertFailsWith<IllegalArgumentException> { InfusionInfoCommand().decode(bad) }
    }

    @Test
    fun `decode throws when frame is shorter than 20 bytes`() {
        assertFailsWith<IllegalArgumentException> {
            InfusionInfoCommand().decode(frame().copyOf(19))
        }
    }

    @Test
    fun `constructor rejects out-of-range inquiryType`() {
        assertFailsWith<IllegalArgumentException> { InfusionInfoCommand(inquiryType = 2) }
    }
}
