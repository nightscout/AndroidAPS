package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgSetBasalProfile(
    deps: Ap550MessageDeps,
    index: Byte,
    values: Array<Double>
) : MessageBase(deps) {

    // index 0-3
    init {
        setCommand(0x3306)
        addParamByte(index)
        for (i in 0..23) {
            addParamInt((values[i] * 100).toInt())
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile: $index")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        // Head baseline: log only. The user-visible notifications are posted by
        // MsgSetSingleBasalProfile (the single-profile write path actually used by AAPS).
        if (result != 1) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile result: $result FAILED!!!")
        } else {
            failed = false
            aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile result: $result")
        }
    }
}