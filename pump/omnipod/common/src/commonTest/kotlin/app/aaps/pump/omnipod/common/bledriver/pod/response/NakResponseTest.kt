package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.NakErrorType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class NakResponseTest {

    @Test fun testValidResponse() {
        val encoded = "0603070009".hexToByteArray()
        val response = NakResponse(encoded)

        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.NAK_RESPONSE, response.responseType)
        assertEquals(ResponseType.NAK_RESPONSE.value, response.messageType)
        assertEquals(NakErrorType.ILLEGAL_PARAM, response.nakErrorType)
        assertEquals(AlarmType.NONE, response.alarmType)
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, response.podStatus)
        assertEquals(0x00.toShort(), response.securityNakSyncCount)
    }
}
