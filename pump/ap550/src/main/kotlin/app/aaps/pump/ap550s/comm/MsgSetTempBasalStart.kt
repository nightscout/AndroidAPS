package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.R

class MsgSetTempBasalStart(
    deps: Ap550MessageDeps,
    private var percent: Int,
    private var durationInHours: Int
) : MessageBase(deps) {
    init {
        setCommand(0x0401)

        //HARDCODED LIMITS
        if (percent < 0) percent = 0
        if(ap550Pump.pumpVersionCode1==0 || ap550Pump.pumpVersionCode1==21){  // DCN15  版本兼容
            if (percent > 200) percent = 200
            addParamByte((percent and 255).toByte())
        }else if(ap550Pump.pumpVersionCode1>=22){                             // DCN16
            if (percent > 300) percent = 300
            addParamInt(percent)
        }
        if (durationInHours < 1) durationInHours = 1
        if (durationInHours > 24) durationInHours = 24

        addParamByte((durationInHours and 255).toByte())
        addParamByte(0.toByte())   // 字节对齐，无意义
        aapsLogger.debug(LTag.PUMPCOMM, "Temp basal start percent: $percent duration hours: $durationInHours")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result != 0) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "Set temp basal start result: $result FAILED!!!")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_temp_basal_error_reason, rh.gs(connectUtil.errorCode2StringRes(result, 2))))
        } else {
            failed = false
            aapsLogger.debug(LTag.PUMPCOMM, "Set temp basal start result: $result")
        }
        ap550Pump.basalStartErrorCode = result
    }
}