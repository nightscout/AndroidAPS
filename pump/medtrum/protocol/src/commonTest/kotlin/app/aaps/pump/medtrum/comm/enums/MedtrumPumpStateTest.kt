package app.aaps.pump.medtrum.comm.enums

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MedtrumPumpStateTest {

    @Test
    fun everyStateIsFoundByItsCode() {
        MedtrumPumpState.entries.forEach { assertEquals(it, MedtrumPumpState.fromByte(it.state), "state $it") }
    }

    @Test
    fun anUnknownCodeIsRefused() {
        assertFailsWith<IllegalArgumentException> { MedtrumPumpState.fromByte(7) }
    }

    @Test
    fun onlyTheStatesOfAStopByThePumpAreSuspended() {
        assertTrue(MedtrumPumpState.HOURLY_MAX_SUSPENDED.isSuspendedByPump())
        assertTrue(MedtrumPumpState.SUSPENDED.isSuspendedByPump())
        assertFalse(MedtrumPumpState.PAUSED.isSuspendedByPump())
        assertFalse(MedtrumPumpState.ACTIVE.isSuspendedByPump())
        assertFalse(MedtrumPumpState.OCCLUSION.isSuspendedByPump())
    }
}
