package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class DefaultStatusResponseTest {

    @Test fun testValidResponse() {
        val encoded = "1D1800A02800000463FF".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertEquals(encoded.asList().sorted(), response.encoded.asList().sorted())
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE.value, response.messageType)
        assertEquals(DeliveryStatus.BASAL_ACTIVE, response.deliveryStatus)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, response.podStatus)
        assertEquals(320.toShort(), response.totalPulsesDelivered)
        assertEquals(5.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(0.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
        assertEquals(280.toShort(), response.minutesSinceActivation)
        assertEquals(1023.toShort(), response.reservoirPulsesRemaining)
    }

    /**
     * response (hex) 1D1905281000004387D3039A
    Status response: 29
    Pod status: RUNNING_BELOW_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: false
    Bolus pulses remaining: 0
    sequence number of last programing command: 2
    Total full pulses delivered: 2640
    Full reservoir pulses remaining: 979
    Time since activation: 4321
    Alert 1 is InActive
    Alert 2 is InActive
    Alert 3 is InActive
    Alert 4 is InActive
    Alert 5 is InActive
    Alert 6 is InActive
    Alert 7 is InActive
    Occlusion alert active false
     */
    @Test fun testValidResponseBelowMin() {
        val encoded = "1D1905281000004387D3039A".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE.value, response.messageType)
        assertEquals(DeliveryStatus.BASAL_ACTIVE, response.deliveryStatus)
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, response.podStatus)
        assertEquals(2.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(0.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
        assertEquals(4321.toShort(), response.minutesSinceActivation)
        assertEquals(979.toShort(), response.reservoirPulsesRemaining)
        assertEquals(2640.toShort(), response.totalPulsesDelivered)
    }

    /**
     * response (hex) 1D180519C00E0039A7FF8085
    Status response: 29
    Pod status: RUNNING_ABOVE_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: false
    Bolus pulses remaining: 14
    sequence number of last programing command: 8
    Total full pulses delivered: 2611
    Full reservoir pulses remaining: 1023
    Time since activation: 3689
    Alert 1 is InActive
    Alert 2 is InActive
    Alert 3 is InActive
    Alert 4 is InActive
    Alert 5 is InActive
    Alert 6 is InActive
    Alert 7 is InActive
    Occlusion alert active false
     */
    @Test fun testValidResponseBolusPulsesRemaining() {
        val encoded = "1D180519C00E0039A7FF8085".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE.value, response.messageType)
        assertEquals(DeliveryStatus.BASAL_ACTIVE, response.deliveryStatus)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, response.podStatus)
        assertEquals(8.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(14.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
        assertEquals(3689.toShort(), response.minutesSinceActivation)
        assertEquals(1023.toShort(), response.reservoirPulsesRemaining)
        assertEquals(2611.toShort(), response.totalPulsesDelivered)
    }

    /** response (hex) 1D990714201F0042ED8801DE
    Status response: 29
    Pod status: RUNNING_BELOW_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: true
    Bolus pulses remaining: 31
    sequence number of last programing command: 4
    Total full pulses delivered: 3624
    Full reservoir pulses remaining: 392
    Time since activation: 4283
     */
    @Test fun testValidResponseReservoirPulsesRemaining() {
        val encoded = "1D990714201F0042ED8801DE".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE.value, response.messageType)
        assertEquals(DeliveryStatus.UNKNOWN, response.deliveryStatus) // Extended bolus active
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, response.podStatus)
        assertEquals(4.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(31.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
        assertEquals(4283.toShort(), response.minutesSinceActivation)
        assertEquals(392.toShort(), response.reservoirPulsesRemaining)
        assertEquals(3624.toShort(), response.totalPulsesDelivered)
    }

    /** response (hex) 1d68002601f400002bff0368
    Status response: 29
    Pod status: RUNNING_BELOW_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: true
    Bolus pulses remaining: 31
    sequence number of last programing command: 4
    Total full pulses delivered: 3624
    Full reservoir pulses remaining: 392
    Time since activation: 4283
     */
    @Test fun testValidResponseBolusPulsesRemaining3() {
        val encoded = "1d68002601f400002bff0368".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(500.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
    }

    /** response (hex) 1d28002e91e400002fff8256
    Status response: 29
    Pod status: RUNNING_BELOW_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: true
    Bolus pulses remaining: 31
    sequence number of last programing command: 4
    Total full pulses delivered: 3624
    Full reservoir pulses remaining: 392
    Time since activation: 4283
     */
    @Test fun testValidResponseBolusPulsesRemaining4() {
        val encoded = "1d28002e91e400002fff8256".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(484.toShort(), response.bolusPulsesRemaining)
        assertTrue(response.activeAlerts.isEmpty())
    }

    /*
    1D980559C820404393FF83AA
    Pod status: RUNNING_ABOVE_MIN_VOLUME
    Basal active: true
    Temp Basal active: false
    Immediate bolus active: false
    Extended bolus active: true
    Bolus pulses remaining: 32
    sequence number of last programing command: 9
    Total full pulses delivered: 2739
    Full reservoir pulses remaining: 1023
    Time since activation: 4324
    Alert 1 is InActive
    Alert 2 is InActive
    Alert 3 is InActive
    Alert 4 is InActive
    Alert 5 is InActive
    Alert 6 is InActive
    Alert 7 is Active
    Occlusion alert active false
    */
    @Test fun testValidResponseActiveAlert1() {
        val encoded = "1D980559C820404393FF83AA".hexToByteArray()
        val response = DefaultStatusResponse(encoded)
        assertContentEquals(encoded, response.encoded)
        assertNotSame(encoded, response.encoded)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE, response.responseType)
        assertEquals(ResponseType.DEFAULT_STATUS_RESPONSE.value, response.messageType)
        assertEquals(DeliveryStatus.UNKNOWN, response.deliveryStatus)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, response.podStatus)
        assertEquals(9.toShort(), response.sequenceNumberOfLastProgrammingCommand)
        assertEquals(32.toShort(), response.bolusPulsesRemaining)
        assertEquals(1, response.activeAlerts.size)
        assertEquals(4324.toShort(), response.minutesSinceActivation)
        assertEquals(1023.toShort(), response.reservoirPulsesRemaining)
        assertEquals(2739.toShort(), response.totalPulsesDelivered)
        assertTrue(response.activeAlerts.contains(AlertType.EXPIRATION))
    }
}
