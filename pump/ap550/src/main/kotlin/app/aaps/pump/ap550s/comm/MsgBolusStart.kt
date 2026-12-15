package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventBolusStart
import app.aaps.core.objects.constraints.ConstraintObject
import kotlin.math.round
import app.aaps.pump.ap550s.R

class MsgBolusStart(
    deps: Ap550MessageDeps,
    private var amount: Double,
    private var bolusType: Int,
    private var bumpVersion: String
) : MessageBase(deps) {

    init {
        setCommand(0x0102)
        // HARDCODED LIMIT
        amount = constraintChecker.applyBolusConstraints(ConstraintObject(amount, aapsLogger)).value()
        addParamInt(round(amount * 100).toInt())
        aapsLogger.debug(LTag.PUMPBTCOMM, "Bolus start : $amount")

        if (bumpVersion != context.getString(R.string.ap550_version_before_DCN18)) {
            addParamInt(bolusType)
            aapsLogger.debug(LTag.PUMPBTCOMM, "Bolus type : $bolusType")
        }

    }

    override fun handleMessage(bytes: ByteArray) {
        val errorCode = intFromBuff(bytes, 0, 1)
        if (errorCode != 0) {
            failed = true
            aapsLogger.debug(LTag.PUMPBTCOMM, "Messsage response: $errorCode FAILED!!")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_bolus_error_reason, rh.gs(connectUtil.errorCode2StringRes(errorCode, 1))))
        } else {
            ap550Pump.injectingErrorCode = 0
            failed = false
            aapsLogger.debug(LTag.PUMPBTCOMM, "Messsage response: $errorCode OK")
            rxBus.send(EventBolusStart(true))   // 大剂量注射开始
            ap550Pump.lastBolusStartTimestamp = dateUtil.now()
            ap550Pump.bolusProgressLastTimeStamp = dateUtil.now()
        }
        ap550Pump.bolusStartErrorCode = errorCode
    }
}