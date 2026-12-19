package app.aaps.pump.omnipod.common.util

import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OmnipodTimeChangeTest {

    @Test
    fun `both DST directions need correction`() {
        assertTrue(OmnipodTimeChange.needsCorrection(3600000, 7200000, false))
        assertTrue(OmnipodTimeChange.needsCorrection(7200000, 3600000, false))
        assertFalse(OmnipodTimeChange.needsCorrection(3600000, 3600000, false))
    }

    @Test
    fun `an unfinished correction needs recovery even when offsets match`() {
        assertTrue(OmnipodTimeChange.needsCorrection(3600000, 3600000, true))
    }

    @Test
    fun `unknown offset is not guessed`() {
        assertFalse(OmnipodTimeChange.needsCorrection(null, 3600000, false))
    }

    @Test
    fun `automatic correction waits for bolus and unconfirmed commands`() {
        assertFalse(OmnipodTimeChange.canProgram(true, false, true, false, false))
        assertFalse(OmnipodTimeChange.canProgram(true, false, false, true, false))
        assertTrue(OmnipodTimeChange.canProgram(true, false, false, false, false))
    }

    @Test
    fun `only our own interrupted correction may resume a suspended pod`() {
        assertFalse(OmnipodTimeChange.canProgram(true, true, false, false, false))
        assertTrue(OmnipodTimeChange.canProgram(true, true, false, false, true))
        assertFalse(OmnipodTimeChange.canProgram(false, false, false, false, true))
    }

    @Test
    fun `attempts are single and retries have a bounded delay`() {
        val handler = OmnipodTimeChange()
        assertTrue(handler.tryStart(0))
        assertFalse(handler.tryStart(60000))
        handler.finish(60000)
        assertFalse(handler.tryStart(119999))
        assertTrue(handler.tryStart(120000))
    }

    @Test
    fun `rate follows the fixed pod offset across both DST transitions`() {
        val program = BasalProgram(listOf(
            BasalProgram.Segment(0, 4, 100),
            BasalProgram.Segment(4, 6, 200),
            BasalProgram.Segment(6, 48, 300)
        ))
        val epochAtOneUtc = 3600000L
        assertEquals(2.0, program.rateAt(epochAtOneUtc, 3600000))
        assertEquals(3.0, program.rateAt(epochAtOneUtc, 7200000))
        assertEquals(1.0, program.rateAt(epochAtOneUtc, -3600000))
    }
}
