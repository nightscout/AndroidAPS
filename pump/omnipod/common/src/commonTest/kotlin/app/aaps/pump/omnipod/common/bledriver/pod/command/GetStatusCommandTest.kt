package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import kotlin.test.Test
import kotlin.test.assertContentEquals

class GetStatusCommandTest {

    @Test fun testGetDefaultStatusResponse() {
        val encoded = GetStatusCommand.Builder()
            .setUniqueId(37879810)
            .setSequenceNumber(15.toShort())
            .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)
            .build()
            .encoded

        assertContentEquals("024200023C030E0100024C".hexToByteArray(), encoded)
    }
}
