package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.comm.MessageBase

// 该命令暂时没有用到，直接返回字节长度不匹配的指令，将来可能会用到
class MsgCRCError(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0306)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val cmd = intFromBuff(bytes, 0, 2)
        aapsLogger.debug(LTag.PUMPCOMM, "cmd: $cmd")
    }
}