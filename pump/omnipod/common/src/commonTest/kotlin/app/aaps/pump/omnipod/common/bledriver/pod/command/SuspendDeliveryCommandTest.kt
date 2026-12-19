package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import kotlin.test.Test
import kotlin.test.assertContentEquals

class SuspendDeliveryCommandTest {

    @Test fun testSuspendDelivery() {
        val encoded = SuspendDeliveryCommand.Builder()
            .setUniqueId(37879811)
            .setSequenceNumber(0.toShort())
            .setNonce(1229869870)
            .setBeepType(BeepType.LONG_SINGLE_BEEP)
            .build()
            .encoded
        assertContentEquals("0242000300131f05494e532e67190a494e532e680000140302811f".hexToByteArray(), encoded)
    }
}
