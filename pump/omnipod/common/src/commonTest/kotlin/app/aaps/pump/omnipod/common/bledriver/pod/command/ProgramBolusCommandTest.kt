package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProgramBolusCommandTest {

    @Test fun testProgramBolusCommand() {
        val encoded = ProgramBolusCommand.Builder()
            .setNumberOfUnits(5.0)
            .setProgramReminder(ProgramReminder(false, true, 0.toByte()))
            .setDelayBetweenPulsesInEighthSeconds(16.toByte())
            .setUniqueId(37879809)
            .setSequenceNumber(14.toShort())
            .setNonce(1229869870)
            .build()
            .encoded

        assertContentEquals("02420001381F1A0E494E532E02010F01064000640064170D4003E800030D4000000000000080F6".hexToByteArray(), encoded)
    }

    // 16.15 * 1000 is 16149.99...: a cut made it 16149, which is not a step of 0.05, so this bolus was refused.
    @Test fun everyStepOf005UpTo30UIsTaken() {
        for (pulses in 1..600) {
            val command = bolus(pulses * 0.05)
            assertTrue("numberOfTenthPulses=${pulses * 10}," in command.toString())
        }
        assertTrue("numberOfTenthPulses=3230," in bolus(16.15).toString())
    }

    @Test fun anAmountOffTheStepIsStillRefused() {
        assertFailsWith<IllegalArgumentException> { bolus(0.07) }
    }

    private fun bolus(units: Double): ProgramBolusCommand = ProgramBolusCommand.Builder()
        .setNumberOfUnits(units)
        .setProgramReminder(ProgramReminder(false, true, 0.toByte()))
        .setDelayBetweenPulsesInEighthSeconds(16.toByte())
        .setUniqueId(37879809)
        .setSequenceNumber(14.toShort())
        .setNonce(1229869870)
        .build()
}
