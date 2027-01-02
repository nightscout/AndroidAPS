package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHistoryNew(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x42F2)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }
    // Handle message taken from MsgHistoryAll
}