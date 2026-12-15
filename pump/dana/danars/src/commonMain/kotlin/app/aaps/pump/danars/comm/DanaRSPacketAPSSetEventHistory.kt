package app.aaps.pump.danars.comm

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.danars.encryption.BleEncryption
import dev.zacsweers.metro.Inject
import kotlinx.datetime.TimeZone

@Inject
class DanaRSPacketAPSSetEventHistory(
    private val aapsLogger: AAPSLogger,
    dateUtil: DateUtil,
    private val danaPump: DanaPump
) : DanaRSPacket() {

    private var packetType: Int = 0
    private var time: Long = 0
    private var param1: Int = 0
    private var param2: Int = 0

    init {
        opCode = BleEncryption.DANAR_PACKET__OPCODE__APS_SET_EVENT_HISTORY
        aapsLogger.debug(LTag.PUMPCOMM, "Set history entry: " + dateUtil.dateAndTimeAndSecondsString(time) + " type: " + packetType + " param1: " + param1 + " param2: " + param2)
    }

    fun with(packetType: Int, time: Long, param1: Int, param2: Int) = this.also {
        it.packetType = packetType
        it.time = time
        it.param1 = param1
        it.param2 = param2
        if ((packetType == DanaPump.HistoryEntry.CARBS.value || packetType == DanaPump.HistoryEntry.BOLUS.value) && param1 <= 0) it.param1 = 0
    }

    override fun getRequestParams(): ByteArray {
        val request = ByteArray(11)
        request[0] = (packetType and 0xff).toByte()
        timeBytes(time, if (danaPump.usingUTC) TimeZone.UTC else SystemTimeZone.current()).copyInto(request, destinationOffset = 1)
        request[7] = (param1 ushr 8 and 0xff).toByte()
        request[8] = (param1 and 0xff).toByte()
        request[9] = (param2 ushr 8 and 0xff).toByte()
        request[10] = (param2 and 0xff).toByte()
        return request
    }

    override fun handleMessage(data: ByteArray) {
        val result = intFromBuff(data, 0, 1)
        if (result != 0) {
            failed = true
            aapsLogger.error(LTag.PUMPCOMM, "Set history entry result: $result ERROR!!!")
        } else {
            failed = false
            aapsLogger.debug(LTag.PUMPCOMM, "Set history entry result: OK")
        }
    }

    override val friendlyName: String = "APS_SET_EVENT_HISTORY"
}