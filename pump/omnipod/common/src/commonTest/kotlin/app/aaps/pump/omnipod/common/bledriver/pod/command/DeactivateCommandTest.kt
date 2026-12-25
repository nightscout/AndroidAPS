package app.aaps.pump.omnipod.common.bledriver.pod.command

import kotlin.test.Test
import kotlin.test.assertContentEquals


class DeactivateCommandTest {

    @Test fun testEncoding() {
        val encoded = DeactivateCommand.Builder()
            .setUniqueId(37879809)
            .setSequenceNumber(5.toShort())
            .setNonce(1229869870)
            .build()
            .encoded

        assertContentEquals("0242000114061C04494E532E001C".hexToByteArray(), encoded)
    }
}
