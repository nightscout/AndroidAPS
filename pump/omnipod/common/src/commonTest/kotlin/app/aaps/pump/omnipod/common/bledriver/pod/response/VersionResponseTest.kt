package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class VersionResponseTest {

    @Test fun testValidResponse() {
        val encoded = "0115040A00010300040208146CC1000954D400FFFFFFFF".hexToByteArray()
        val response = VersionResponse(encoded)

        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.ACTIVATION_RESPONSE, response.responseType)
        assertEquals(ResponseType.ActivationResponseType.GET_VERSION_RESPONSE, response.activationResponseType)
        assertEquals(ResponseType.ACTIVATION_RESPONSE.value, response.messageType)
        assertEquals(21.toShort(), response.messageLength)
        assertEquals(4.toShort(), response.firmwareVersionMajor)
        assertEquals(10.toShort(), response.firmwareVersionMinor)
        assertEquals(0.toShort(), response.firmwareVersionInterim)
        assertEquals(1.toShort(), response.bleVersionMajor)
        assertEquals(3.toShort(), response.bleVersionMinor)
        assertEquals(0.toShort(), response.bleVersionInterim)
        assertEquals(4.toShort(), response.productId)
        assertEquals(PodStatus.FILLED, response.podStatus)
        assertEquals(135556289L, response.lotNumber)
        assertEquals(611540L, response.podSequenceNumber)
        assertEquals(0.toByte(), response.rssi)
        assertEquals(0.toByte(), response.receiverLowerGain)
        assertEquals(4294967295L, response.uniqueIdReceivedInCommand)
    }
}
