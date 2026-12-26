package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgPCCommStart constructor(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3001)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "PC comm start received")
    }
}