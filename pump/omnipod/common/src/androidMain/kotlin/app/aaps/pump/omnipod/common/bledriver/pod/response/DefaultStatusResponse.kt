package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.util.AlertUtil
import app.aaps.pump.omnipod.common.bledriver.pod.util.byValue
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import java.util.EnumSet
import kotlin.experimental.and

class DefaultStatusResponse(
    encoded: ByteArray
) : ResponseBase(ResponseType.DEFAULT_STATUS_RESPONSE, encoded) {

    val messageType: Byte = encoded[0]

    private var first4bytes = BigEndianByteBuffer.wrap(byteArrayOf(encoded[2], encoded[3], encoded[4], encoded[5])).getInt()
    private var last4bytes = BigEndianByteBuffer.wrap(byteArrayOf(encoded[6], encoded[7], encoded[8], encoded[9])).getInt()

    val podStatus: PodStatus = byValue((encoded[1] and 0x0f), PodStatus.UNKNOWN)
    val deliveryStatus: DeliveryStatus = byValue(((encoded[1].toInt() and 0xff) shr 4 and 0x0f).toByte(), DeliveryStatus.UNKNOWN)

    val totalPulsesDelivered: Short = (first4bytes ushr 11 ushr 4 and 0x1FFF).toShort()
    val sequenceNumberOfLastProgrammingCommand: Short = (first4bytes ushr 11 and 0X0F).toShort()
    val bolusPulsesRemaining: Short = (first4bytes and 0X7FF).toShort()

    val activeAlerts: EnumSet<AlertType> =
        AlertUtil.decodeAlertSet((last4bytes ushr 10 ushr 13 and 0xFF).toByte())
    val minutesSinceActivation: Short = ((last4bytes ushr 10 and 0x1FFF)).toShort()
    val reservoirPulsesRemaining: Short = (last4bytes and 0X3FF).toShort()

    override fun toString(): String {
        return "DefaultStatusResponse(" +
            "messageType=$messageType" +
            ", deliveryStatus=$deliveryStatus" +
            ", podStatus=$podStatus" +
            ", totalPulsesDelivered=$totalPulsesDelivered" +
            ", sequenceNumberOfLastProgrammingCommand=$sequenceNumberOfLastProgrammingCommand" +
            ", bolusPulsesRemaining=$bolusPulsesRemaining" +
            ", activeAlerts=$activeAlerts" +
            ", minutesSinceActivation=$minutesSinceActivation" +
            ", reservoirPulsesRemaining=$reservoirPulsesRemaining)"
    }
}

infix fun Byte.ushr(i: Int) = toInt() ushr i
infix fun Byte.shl(i: Int): Int = toInt() shl i
