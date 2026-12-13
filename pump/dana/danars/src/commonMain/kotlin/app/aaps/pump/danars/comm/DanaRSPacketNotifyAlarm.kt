package app.aaps.pump.danars.comm

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.danars.encryption.BleEncryption
import dev.zacsweers.metro.Inject

/** An alarm the pump sends while it is connected. It becomes an alert ([DanaAlerts.alarm]). */
@Inject
class DanaRSPacketNotifyAlarm(
    private val aapsLogger: AAPSLogger,
    private val danaAlerts: DanaAlerts
) : DanaRSPacket() {

    init {
        type = BleEncryption.DANAR_PACKET__TYPE_NOTIFY
        opCode = BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(data: ByteArray) {
        val alarmCode = byteArrayToInt(getBytes(data, DATA_START, 1))
        val kind = DanaRSAlarmCodes.ofNotify(alarmCode)
        // Not an alarm: nothing to tell
        if (kind == null) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "Not an alarm code: $alarmCode")
            return
        }
        danaAlerts.alarm(kind)
    }

    override val friendlyName: String = "NOTIFY__ALARM"
}
