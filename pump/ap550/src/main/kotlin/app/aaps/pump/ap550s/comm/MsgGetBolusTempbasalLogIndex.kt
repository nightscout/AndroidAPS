package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey

class MsgGetBolusTempbasalLogIndex(
    deps: Ap550MessageDeps
) : MessageBase(deps) {


    init {
        setCommand(0x0A06)
        aapsLogger.debug(LTag.PUMPCOMM, "发送获取大剂量/临时基础率最新历史记录下标的命令")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到获取大剂量/临时基础率最新历史记录下标命令的回复")
        if(bytes.isNotEmpty()){
            preferences.put(Ap550BooleanNonKey.IsGetBolusTempbasalLogIndex, true)
            ap550Pump.tempBasalIndex = intFromBuff(bytes, 0, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "tempBasalIndex = : ${ap550Pump.tempBasalIndex}")
            ap550Pump.bolusIndex = intFromBuff(bytes, 4, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "bolusIndex = : ${ap550Pump.bolusIndex}")
        }
    }

}