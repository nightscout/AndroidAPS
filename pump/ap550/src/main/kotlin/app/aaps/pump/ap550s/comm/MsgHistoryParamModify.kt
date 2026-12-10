package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.database.Ap550HistoryRecord

class MsgHistoryParamModify(
    deps: Ap550MessageDeps
) : MsgHistoryAll(deps) {

    init {
        setCommand(0x310E)
        aapsLogger.debug(LTag.PUMPCOMM, "发送获取设置参数修改记录的指令")
    }
    // Handle message taken from MsgHistoryAll

}