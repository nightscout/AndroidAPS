package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import kotlin.test.Test
import kotlin.test.assertContentEquals

class ProgramBeepsCommandTest {

    @Test fun testPlayTestBeep() {
        val encoded = ProgramBeepsCommand.Builder()
            .setUniqueId(37879810)
            .setSequenceNumber(11.toShort())
            .setImmediateBeepType(BeepType.FOUR_TIMES_BIP_BEEP)
            .setBasalReminder(ProgramReminder(false, false, 0.toByte()))
            .setTempBasalReminder(ProgramReminder(false, false, 0.toByte()))
            .setBolusReminder(ProgramReminder(false, false, 0.toByte()))
            .build()
            .encoded

        assertContentEquals("024200022C061E0402000000800F".hexToByteArray(), encoded)
    }
}
