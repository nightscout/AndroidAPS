package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType.StatusResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.util.AlertUtil
import app.aaps.pump.omnipod.common.bledriver.pod.util.byValue
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import kotlin.experimental.and

class AlarmStatusResponse(
    encoded: ByteArray
) : AdditionalStatusResponseBase(StatusResponseType.ALARM_STATUS, encoded) {

    val messageType: Byte = encoded[0]
    val messageLength: Short = (encoded[1].toInt() and 0xff).toShort()
    val additionalStatusResponseType: Byte = encoded[2]
    val podStatus: PodStatus = byValue((encoded[3] and 0x0f), PodStatus.UNKNOWN)
    val deliveryStatus: DeliveryStatus = byValue((encoded[4] and 0x0f), DeliveryStatus.UNKNOWN)
    val bolusPulsesRemaining: Short = (BigEndianByteBuffer.wrap(byteArrayOf(encoded[5], encoded[6])).getShort() and 2047)
    val sequenceNumberOfLastProgrammingCommand: Short = (encoded[7] and 0x0f).toShort()
    val totalPulsesDelivered: Short = BigEndianByteBuffer.wrap(byteArrayOf(encoded[8], encoded[9])).getShort()
    val alarmType: AlarmType = byValue(encoded[10], AlarmType.UNKNOWN)
    val alarmTime: Short = BigEndianByteBuffer.wrap(byteArrayOf(encoded[11], encoded[12])).getShort()
    val reservoirPulsesRemaining: Short = BigEndianByteBuffer.wrap(byteArrayOf(encoded[13], encoded[14])).getShort()
    val minutesSinceActivation: Short = BigEndianByteBuffer.wrap(byteArrayOf(encoded[15], encoded[16])).getShort()
    val activeAlerts: Set<AlertType> = AlertUtil.decodeAlertSet(encoded[17])
    val occlusionAlarm: Boolean
    val pulseInfoInvalid: Boolean
    val podStatusWhenAlarmOccurred: PodStatus
    val immediateBolusWhenAlarmOccurred: Boolean
    val occlusionType: Byte
    val occurredWhenFetchingImmediateBolusActiveInformation: Boolean
    val rssi: Short
    val receiverLowerGain: Short
    val podStatusWhenAlarmOccurred2: PodStatus
    val returnAddressOfPodAlarmHandlerCaller: Short

    // raw byte 19, kept alongside its decoded sub-fields above so a PDM Ref code can be built from it later
    val rawErrorEventByte: Byte = encoded[19]

    init {
        val alarmFlags = encoded[18]
        occlusionAlarm = (alarmFlags.toInt() and 1) == 1
        pulseInfoInvalid = alarmFlags shr 1 and 1 == 1
        val byte19 = encoded[19]
        val byte20 = encoded[20]
        podStatusWhenAlarmOccurred = byValue((byte19 and 0x0f), PodStatus.UNKNOWN)
        immediateBolusWhenAlarmOccurred = byte19 shr 4 and 1 == 1
        occlusionType = ((byte19 shr 5 and 3).toByte())
        occurredWhenFetchingImmediateBolusActiveInformation = byte19 shr 7 and 1 == 1
        rssi = (byte20 and 0x3f).toShort()
        receiverLowerGain = ((byte20 shr 6 and 0x03).toShort())
        podStatusWhenAlarmOccurred2 = byValue((encoded[21] and 0x0f), PodStatus.UNKNOWN)
        returnAddressOfPodAlarmHandlerCaller = BigEndianByteBuffer.wrap(byteArrayOf(encoded[22], encoded[23])).getShort()
    }

    // PDM-style "Ref: TT-VVVHH-IIIRR-FFF" fault reference, ported from OmnipodKit's DetailedStatus.dashPdmRef
    // (OmnipodCommon/MessageBlocks/DetailedStatus.swift, loopandlearn/OmnipodKit).
    // The reservoir/insulin unit truncation naturally reproduces the PDM's "50+ units" sentinel as 51, same as there.
    val pdmRef: String?
        get() {
            val tt = alarmType.pdmFaultCategory?.tt ?: return null
            val vvv = rawErrorEventByte.toInt() and 0xff
            val alarmMinutes = alarmTime.toInt() and 0xffff
            val activeMinutes = minutesSinceActivation.toInt() and 0xffff
            val hh = (if (alarmMinutes == 0 || alarmMinutes == 0xffff) activeMinutes else alarmMinutes) / 60
            val iii = (totalPulsesDelivered.toInt() * PodConstants.POD_PULSE_BOLUS_UNITS).toInt()
            val rr = (reservoirPulsesRemaining.toInt() * PodConstants.POD_PULSE_BOLUS_UNITS).toInt()
            val fff = alarmType.value.toInt() and 0xff
            return "${tt.zeroPadded(2)}-${vvv.zeroPadded(3)}${hh.zeroPadded(2)}-${iii.zeroPadded(3)}${rr.zeroPadded(2)}-${fff.zeroPadded(3)}"
        }

    /** The number with zeros in front up to [width] characters, the sign included: what `%0<width>d` writes. */
    private fun Int.zeroPadded(width: Int): String =
        if (this < 0) "-" + (-toLong()).toString().padStart(width - 1, '0') else toString().padStart(width, '0')

    override fun toString(): String {
        return "AlarmStatusResponse(" +
            "messageType=$messageType, " +
            "messageLength=$messageLength, " +
            "additionalStatusResponseType=$additionalStatusResponseType, " +
            "podStatus=$podStatus, " +
            "deliveryStatus=$deliveryStatus, " +
            "bolusPulsesRemaining=$bolusPulsesRemaining, " +
            "sequenceNumberOfLastProgrammingCommand=$sequenceNumberOfLastProgrammingCommand, " +
            "totalPulsesDelivered=$totalPulsesDelivered, " +
            "alarmType=$alarmType, " +
            "alarmTime=$alarmTime, " +
            "reservoirPulsesRemaining=$reservoirPulsesRemaining, " +
            "minutesSinceActivation=$minutesSinceActivation, " +
            "activeAlerts=$activeAlerts, " +
            "occlusionAlarm=$occlusionAlarm, " +
            "pulseInfoInvalid=$pulseInfoInvalid, " +
            "podStatusWhenAlarmOccurred=$podStatusWhenAlarmOccurred, " +
            "immediateBolusWhenAlarmOccurred=$immediateBolusWhenAlarmOccurred, " +
            "occlusionType=$occlusionType, " +
            "occurredWhenFetchingImmediateBolusActiveInformation=$occurredWhenFetchingImmediateBolusActiveInformation, " +
            "rssi=$rssi, " +
            "receiverLowerGain=$receiverLowerGain, " +
            "podStatusWhenAlarmOccurred2=$podStatusWhenAlarmOccurred2, " +
            "returnAddressOfPodAlarmHandlerCaller=$returnAddressOfPodAlarmHandlerCaller" +
            ")"
    }

    infix fun Byte.shr(i: Int): Int = toInt() shr i
}
