package app.aaps.pump.omnipod.common.bledriver.pod.command

import kotlin.test.Test
import kotlin.test.assertContentEquals


class GetVersionCommandTest {

    @Test fun testEncoding() {
        val encoded = GetVersionCommand.Builder()
            .setSequenceNumber(0.toShort())
            .setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID)
            .build()
            .encoded

        assertContentEquals("FFFFFFFF00060704FFFFFFFF82B2".hexToByteArray(), encoded)
    }
}
