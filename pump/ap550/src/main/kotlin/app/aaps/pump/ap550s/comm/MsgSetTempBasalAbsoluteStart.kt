package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import kotlin.math.roundToInt

class MsgSetTempBasalAbsoluteStart(
    deps: Ap550MessageDeps,
    private var absoluteRate: Double,
    private var durationInHours: Int
) : MessageBase(deps) {

    init {
        setCommand(0x020e)

        if (durationInHours < 1) durationInHours = 1
        if (durationInHours > 24) durationInHours = 24
        val absoluteRateInt = (absoluteRate * 1000).roundToInt()
        addParamInt(absoluteRateInt)
        addParamByte((durationInHours and 255).toByte())
        addParamByte(0.toByte())   // 字节对齐，无意义
        aapsLogger.debug(LTag.PUMPCOMM, "Temp basal start: $absoluteRate duration hours: $durationInHours")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result != 0) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "Set temp basal start result: $result FAILED!!!")
        } else {
            failed = false
            aapsLogger.debug(LTag.PUMPCOMM, "Set temp basal start result: $result")
        }
        ap550Pump.basalStartErrorCode = result
    }
}