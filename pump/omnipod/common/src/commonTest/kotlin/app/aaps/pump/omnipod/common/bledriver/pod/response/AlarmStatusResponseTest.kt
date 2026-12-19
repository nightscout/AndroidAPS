package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull

class AlarmStatusResponseTest {

    @Test fun testValidResponse() {
        val encoded = "021602080100000501BD00000003FF01950000000000670A".hexToByteArray()
        val response = AlarmStatusResponse(encoded)

        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.ADDITIONAL_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.ADDITIONAL_STATUS_RESPONSE.value, response.messageType)
        assertEquals(ResponseType.StatusResponseType.ALARM_STATUS, response.statusResponseType)
        assertEquals(ResponseType.StatusResponseType.ALARM_STATUS.value, response.additionalStatusResponseType)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, response.podStatus)
        assertEquals(DeliveryStatus.BASAL_ACTIVE, response.deliveryStatus)
        assertEquals(0.toShort(), response.bolusPulsesRemaining)
        assertEquals(5.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(445.toShort(), response.totalPulsesDelivered)
        assertEquals(AlarmType.NONE, response.alarmType)
        assertEquals(0.toShort(), response.alarmTime)
        assertEquals(1023.toShort(), response.reservoirPulsesRemaining)
        assertEquals(405.toShort(), response.minutesSinceActivation)
        assertEquals(0, response.activeAlerts.size)
        assertFalse(response.occlusionAlarm)
        assertFalse(response.pulseInfoInvalid)
        assertEquals(PodStatus.UNINITIALIZED, response.podStatusWhenAlarmOccurred)
        assertFalse(response.immediateBolusWhenAlarmOccurred)
        assertEquals(0x00.toByte(), response.occlusionType)
        assertFalse(response.occurredWhenFetchingImmediateBolusActiveInformation)
        assertEquals(0.toShort(), response.rssi)
        assertEquals(0.toShort(), response.receiverLowerGain)
        assertEquals(PodStatus.UNINITIALIZED, response.podStatusWhenAlarmOccurred2)
        assertEquals(26378.toShort(), response.returnAddressOfPodAlarmHandlerCaller)
    }

    @Test fun testPdmRefUsesAlarmTimeWhenValid() {
        val response = createResponseWithTimes(alarmTime = 180, minutesSinceActivation = 900)

        assertEquals("19-00003-02251-062", response.pdmRef)
    }

    @Test fun testPdmRefFallsBackWhenAlarmTimeIsZero() {
        val response = createResponseWithTimes(alarmTime = 0, minutesSinceActivation = 900)

        assertEquals("19-00015-02251-062", response.pdmRef)
    }

    @Test fun testPdmRefFallsBackWhenAlarmTimeIsFFFF() {
        val response = createResponseWithTimes(alarmTime = 0xffff, minutesSinceActivation = 900)

        assertEquals("19-00015-02251-062", response.pdmRef)
    }

    @Test fun testPdmRefIsNullWhenThereIsNoFault() {
        val response = createResponse(AlarmType.NONE.value.toInt() and 0xff)

        assertEquals(AlarmType.NONE, response.alarmType)
        assertNull(response.pdmRef)
    }

    @Test fun testPdmRefKeepsTheRawByteForAnUnrecognizedFaultCode() {
        // 0xb0 falls in a gap between ALARM_BLE_REQ_STUCK_HIGH (0xaf) and ALARM_BLE_STATE_MACHINE_1 (0xb1):
        // byValue() collapses it to UNKNOWN, no pdmRef should be returned.
        val response = createResponse(0xb0)

        assertEquals(AlarmType.UNKNOWN, response.alarmType)
        assertNull(response.pdmRef)
    }

    @Test fun testPdmRefUsesReservoirEmptyRefType() {
        val response = createResponse(AlarmType.ALARM_EMPTY_RESERVOIR.value.toInt() and 0xff)

        assertEquals("14-00003-02251-024", response.pdmRef)
    }

    @Test fun testPdmRefUsesAutoOffRefType() {
        val response = createResponse(AlarmType.ALARM_ALERT0.value.toInt() and 0xff)

        assertEquals("15-00003-02251-041", response.pdmRef)
    }

    @Test fun testPdmRefUsesPodExpiredRefType() {
        val response = createResponse(AlarmType.ALARM_PUMP_EXPIRED.value.toInt() and 0xff)

        assertEquals("16-00003-02251-028", response.pdmRef)
    }

    @Test fun testPdmRefUsesOccludedRefType() {
        val response = createResponse(AlarmType.ALARM_OCCLUDED.value.toInt() and 0xff)

        assertEquals("17-00003-02251-020", response.pdmRef)
    }

    private fun createResponseWithTimes(alarmTime: Int, minutesSinceActivation: Int): AlarmStatusResponse =
        createResponse(AlarmType.ALARM_FLASH_FAILURE.value.toInt() and 0xff, alarmTime, minutesSinceActivation)

    private fun createResponse(alarmTypeByteValue: Int, alarmTime: Int = 180, minutesSinceActivation: Int = 900): AlarmStatusResponse {
        val encoded = "021602080100000501BD00000003FF01950000000000670A".hexToByteArray()
        encoded[10] = alarmTypeByteValue.toByte()
        encoded[11] = (alarmTime shr 8).toByte()
        encoded[12] = alarmTime.toByte()
        encoded[15] = (minutesSinceActivation shr 8).toByte()
        encoded[16] = minutesSinceActivation.toByte()
        return AlarmStatusResponse(encoded)
    }
}
