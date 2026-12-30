package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import kotlin.test.Test
import kotlin.test.assertContentEquals

class StopDeliveryCommandTest {

    @Test fun testStopTempBasal() {
        val encoded = StopDeliveryCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(0.toShort())
            .setNonce(1229869870)
            .setDeliveryType(StopDeliveryCommand.DeliveryType.TEMP_BASAL)
            .setBeepType(BeepType.LONG_SINGLE_BEEP)
            .build()
            .encoded

        assertContentEquals("0242000300071F05494E532E6201B1".hexToByteArray(), encoded)
    }

    @Test fun testSuspendDelivery() {
        val encoded = StopDeliveryCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(2.toShort())
            .setNonce(1229869870)
            .setDeliveryType(StopDeliveryCommand.DeliveryType.ALL)
            .setBeepType(BeepType.SILENT)
            .build()
            .encoded

        assertContentEquals("0242000308071F05494E532E078287".hexToByteArray(), encoded)
    }

    @Test fun `the stop of a temp basal a real pod got`() {
        // Sent to a real pod (firmware 4.10.0) on 2026-12-12. The pod had stopped at 80 hours three minutes before, so
        // it answered with its fault; RealDashPodResponseTest has the answer.
        val encoded = StopDeliveryCommand.Builder()
            .setUniqueId(0x1091)
            .setSequenceNumber(2.toShort())
            .setNonce(1229869870)
            .setDeliveryType(StopDeliveryCommand.DeliveryType.TEMP_BASAL)
            .setBeepType(BeepType.SILENT)
            .build()
            .encoded

        assertContentEquals("0000109108071f05494e532e028151".hexToByteArray(), encoded)
    }

    // TODO test cancel bolus
}
