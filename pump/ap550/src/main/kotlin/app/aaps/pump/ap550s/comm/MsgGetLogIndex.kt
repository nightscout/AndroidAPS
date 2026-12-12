package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey

class MsgGetLogIndex(
    deps: Ap550MessageDeps
) : MessageBase(deps) {


    init {
        setCommand(0x0A01)
        aapsLogger.debug(LTag.PUMPCOMM, "发送获取日志初始索引号的命令")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到获取日志初始索引号命令回复")
        if(bytes.isNotEmpty()){
            preferences.put(Ap550BooleanNonKey.IsGetLogIndex, true)
            ap550Pump.otherIndex = intFromBuff(bytes, 0, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "otherIndex = : ${ap550Pump.otherIndex}")
            ap550Pump.basicIndex = intFromBuff(bytes, 4, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "basicIndex = : ${ap550Pump.basicIndex}")
        }
    }

}