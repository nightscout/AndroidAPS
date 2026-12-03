package app.aaps.pump.danars.comm

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.pump.danars.encryption.BleEncryption
import dev.zacsweers.metro.Inject

@Inject
class DanaRSPacketOptionSetPumpTime(
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil
) : DanaRSPacket() {

    private var time: Long = 0
    var error = 0

    init {
        opCode = BleEncryption.DANAR_PACKET__OPCODE_OPTION__SET_PUMP_TIME
    }

    // Logged here, not in init: there the time is not set yet
    fun with(time: Long) = this.also {
        this.time = time
        aapsLogger.debug(LTag.PUMPCOMM, "Setting pump time " + dateUtil.dateAndTimeAndSecondsString(time))
    }

    override fun getRequestParams(): ByteArray = timeBytes(time, SystemTimeZone.current())

    override fun handleMessage(data: ByteArray) {
        val result = intFromBuff(data, 0, 1)
        @Suppress("LiftReturnOrAssignment")
        if (result == 0) {
            aapsLogger.debug(LTag.PUMPCOMM, "Result OK")
            failed = false
        } else {
            aapsLogger.error("Result Error: $result")
            failed = true
        }
    }

    override val friendlyName: String = "OPTION__SET_PUMP_TIME"
}