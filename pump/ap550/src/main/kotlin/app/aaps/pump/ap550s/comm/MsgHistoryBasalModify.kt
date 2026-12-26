package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.database.Ap550HistoryRecord

class MsgHistoryBasalModify(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x310F)
        aapsLogger.debug(LTag.PUMPCOMM, "发送获取泵基础率修改历史的指令")
    }
    // Handle message taken from MsgHistoryAll

}