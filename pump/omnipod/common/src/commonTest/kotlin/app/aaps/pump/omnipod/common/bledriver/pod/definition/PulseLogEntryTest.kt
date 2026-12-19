package app.aaps.pump.omnipod.common.bledriver.pod.definition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue


/**
 * [PulseLogEntry.decode] against the openaps/openomni wiki's documented bit layout - see
 * [PulseLogEntry]'s class doc for the source and the manual bit-by-bit verification this
 * golden value was checked against.
 */
class PulseLogEntryTest {

    @Test
    fun `decodes the openomni wiki's own worked example`() {
        val entry = PulseLogEntry.decode(0x51213E00.toInt())

        assertEquals(20, entry.encoder)
        assertTrue(entry.load2Active)
        assertEquals(PulseLogEntryType.BASAL, entry.pulseMode)
        assertFalse(entry.lowReservoir)
        assertEquals(0, entry.immediateBolusTick)
        assertEquals(125, entry.loadCountVal)
        assertFalse(entry.lastComparatorRead)
        assertFalse(entry.faultFlag)
        assertEquals(0, entry.lastEncoderValue)
    }

    @Test
    fun `decodes a synthetic entry exercising every field`() {
        val entry = PulseLogEntry.decode(0x147C96FB.toInt())

        assertEquals(5, entry.encoder)
        assertFalse(entry.load2Active)
        assertEquals(PulseLogEntryType.BOLUS, entry.pulseMode)
        assertTrue(entry.lowReservoir)
        assertEquals(6, entry.immediateBolusTick)
        assertEquals(300, entry.loadCountVal)
        assertTrue(entry.lastComparatorRead)
        assertTrue(entry.faultFlag)
        assertEquals(-5, entry.lastEncoderValue)
    }

    @Test
    fun `pulseMode covers every documented mode`() {
        assertEquals(PulseLogEntryType.NONE, PulseLogEntry.decode(0x00000000.toInt()).pulseMode)
        assertEquals(PulseLogEntryType.BASAL, PulseLogEntry.decode(0x00200000.toInt()).pulseMode)
        assertEquals(PulseLogEntryType.TEMP_BASAL, PulseLogEntry.decode(0x00400000.toInt()).pulseMode)
        assertEquals(PulseLogEntryType.BOLUS, PulseLogEntry.decode(0x00600000.toInt()).pulseMode)
        assertEquals(PulseLogEntryType.EXTENDED_BOLUS, PulseLogEntry.decode(0x00800000.toInt()).pulseMode)
    }

    @Test
    fun `pulseMode falls back to UNKNOWN for undefined raw values`() {
        assertEquals(PulseLogEntryType.UNKNOWN, PulseLogEntry.decode(0x00E00000.toInt()).pulseMode)
    }

    @Test
    fun `lastEncoderValue sign-extends the 6-bit field correctly`() {
        assertEquals(0, PulseLogEntry.decode(0x00000000.toInt()).lastEncoderValue)
        assertEquals(31, PulseLogEntry.decode(0x0000001F.toInt()).lastEncoderValue)
        assertEquals(-32, PulseLogEntry.decode(0x00000020.toInt()).lastEncoderValue)
        assertEquals(-1, PulseLogEntry.decode(0x0000003F.toInt()).lastEncoderValue)
    }

    @Test
    fun `decodeAll maps a list of dwords in order`() {
        val entries = PulseLogEntry.decodeAll(listOf(0x00000000.toInt(), 0x00600000.toInt()))

        assertEquals(2, entries.size)
        assertEquals(PulseLogEntryType.NONE, entries[0].pulseMode)
        assertEquals(PulseLogEntryType.BOLUS, entries[1].pulseMode)
    }
}
