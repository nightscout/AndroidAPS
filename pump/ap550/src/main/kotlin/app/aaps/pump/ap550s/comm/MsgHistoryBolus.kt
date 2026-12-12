package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHistoryBolus(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x3101)
        aapsLogger.debug(LTag.PUMPCOMM, "MsgHistoryBolus New message")
    }
    // Handle message taken from MsgHistoryAll
}