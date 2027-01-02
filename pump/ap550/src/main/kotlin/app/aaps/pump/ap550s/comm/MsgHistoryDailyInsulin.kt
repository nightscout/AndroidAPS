package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHistoryDailyInsulin(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x3102)
        aapsLogger.debug(LTag.PUMPCOMM, "MsgHistoryDailyInsulin New message")
    }
    // Handle message taken from MsgHistoryAll
}