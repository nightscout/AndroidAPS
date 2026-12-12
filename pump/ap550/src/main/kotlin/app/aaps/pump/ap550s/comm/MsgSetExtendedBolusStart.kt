package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.ap550s.R

class MsgSetExtendedBolusStart(
    deps: Ap550MessageDeps,
    private var amount: Double,
    private var halfhours: Byte

) : MessageBase(deps) {

    init {
        setCommand(0x0407)
        aapsLogger.debug(LTag.PUMPBTCOMM, "New message")
        // HARDCODED LIMITS
        if (halfhours < 1) halfhours = 1
        if (halfhours > 16) halfhours = 16
        addParamInt((amount * 100).toInt())
        constraintChecker.applyBolusConstraints(ConstraintObject(amount, aapsLogger)).value()
        addParamByte(halfhours)
        addParamByte(0)  // 字节对齐，无意义
        aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus start: " + (amount * 100).toInt() / 100.0 + "U halfhours: " + halfhours.toInt())
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result != 0) {
            failed = true
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus start result: $result FAILED!!!")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_extended_bolus_error_reason, rh.gs(connectUtil.errorCode2StringRes(result, 3))))
        } else {
            failed = false
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus start result: $result")
        }
        ap550Pump.extendedBolusStartErrorCode = result
    }
}