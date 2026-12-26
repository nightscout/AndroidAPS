package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHistoryBasalHour(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x310A)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }
    // Handle message taken from MsgHistoryAll
}