package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.ap550s.R
import kotlin.math.roundToInt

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
        // Amount already constrained in IU (queue) and at the cU boundary. Apply the final bolus limits
        // here before sending, then round: a cut gave less, e.g. 1.15 * 100 = 114.99999999999999
        // would otherwise be sent as 1.14 U.
        amount = constraintChecker.applyBolusConstraints(ConstraintObject(amount, aapsLogger)).value()
        val hundredths = (amount * 100).roundToInt()
        addParamInt(hundredths)
        addParamByte(halfhours)
        addParamByte(0)  // 字节对齐，无意义
        aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus start: " + hundredths / 100.0 + "U halfhours: " + halfhours.toInt())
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