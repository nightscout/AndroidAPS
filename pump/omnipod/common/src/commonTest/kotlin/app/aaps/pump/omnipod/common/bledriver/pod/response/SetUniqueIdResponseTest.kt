package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class SetUniqueIdResponseTest {

    @Test fun testValidResponse() {
        val encoded = "011B13881008340A50040A00010300040308146CC1000954D402420001".hexToByteArray()
        val response = SetUniqueIdResponse(encoded)

        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.ACTIVATION_RESPONSE, response.responseType)
        assertEquals(ResponseType.ActivationResponseType.SET_UNIQUE_ID_RESPONSE, response.activationResponseType)
        assertEquals(ResponseType.ACTIVATION_RESPONSE.value, response.messageType)
        assertEquals(27.toShort(), response.messageLength)
        assertEquals(5000.toShort(), response.pulseVolumeInTenThousandthMicroLiter)
        assertEquals(16.toShort(), response.pumpRate)
        assertEquals(8.toShort(), response.primePumpRate)
        assertEquals(52.toShort(), response.numberOfEngagingClutchDrivePulses)
        assertEquals(10.toShort(), response.numberOfPrimePulses)
        assertEquals(80.toShort(), response.podExpirationTimeInHours)
        assertEquals(4.toShort(), response.firmwareVersionMajor)
        assertEquals(10.toShort(), response.firmwareVersionMinor)
        assertEquals(0.toShort(), response.firmwareVersionInterim)
        assertEquals(1.toShort(), response.bleVersionMajor)
        assertEquals(3.toShort(), response.bleVersionMinor)
        assertEquals(0.toShort(), response.bleVersionInterim)
        assertEquals(4.toShort(), response.productId)
        assertEquals(PodStatus.UID_SET, response.podStatus)
        assertEquals(135556289L, response.lotNumber)
        assertEquals(611540L, response.podSequenceNumber)
        assertEquals(37879809L, response.uniqueIdReceivedInCommand)
    }
}
