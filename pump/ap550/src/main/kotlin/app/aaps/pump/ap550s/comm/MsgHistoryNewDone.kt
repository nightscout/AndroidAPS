package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHistoryNewDone(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x42F1)
        ap550Pump.historyDoneReceived = false
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.historyDoneReceived = true
        aapsLogger.debug(LTag.PUMPCOMM, "History new done received")
    }
}