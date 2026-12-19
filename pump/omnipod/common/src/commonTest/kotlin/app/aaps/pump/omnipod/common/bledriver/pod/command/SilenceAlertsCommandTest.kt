package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SilenceAlertsCommandTest {

    @Test fun testSilenceLowReservoirAlert() {
        val encoded = SilenceAlertsCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(1.toShort())
            .setNonce(1229869870)
            .setAlertTypes(setOf(AlertType.LOW_RESERVOIR))
            .build()
            .encoded

        assertContentEquals("0242000304071105494E532E1081CE".hexToByteArray(), encoded)
    }

    // The three commands below are the ones the driver sent to a real Dash pod on 2026-12-11 (firmware 4.10.0, the pod
    // of `RealDashPodResponseTest`). The pod took each of them and silenced only the slot it was asked for; its
    // answers are in that test.

    @Test fun `the silence of low reservoir that a real pod took`() {
        assertEquals("0000109108071105494e532e1001ae", silence(sequence = 2, AlertType.LOW_RESERVOIR))
    }

    @Test fun `the silence of the pod change reminder that a real pod took`() {
        assertEquals("0000109108071105494e532e0801fe", silence(sequence = 2, AlertType.USER_SET_EXPIRATION))
    }

    @Test fun `the silence of low reservoir with another sequence number that a real pod took`() {
        assertEquals("0000109120071105494e532e1082de", silence(sequence = 8, AlertType.LOW_RESERVOIR))
    }

    private fun silence(sequence: Int, alert: AlertType): String =
        (SilenceAlertsCommand.Builder()
                .setUniqueId(REAL_POD_ID)
                .setSequenceNumber(sequence.toShort())
                .setNonce(1229869870)
                .setAlertTypes(setOf(alert))
                .build()
                .encoded).toHex()

    private companion object {

        /** The id of that pod: the first four bytes of each command. */
        const val REAL_POD_ID = 0x1091
    }
}
