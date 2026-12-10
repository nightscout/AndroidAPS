package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.R
import kotlinx.coroutines.launch

class MsgSetTempBasalStop(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0403)
        aapsLogger.debug(LTag.PUMPBTCOMM, "Temp basal stop")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result == 1) {
            failed = false
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set temp basal stop result: $result")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_temp_basal_stopped_by_aaps))
        } else if (result == 2) {
            failed = false
            scope.launch { commandQueue.cancelTempBasal(true) }
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_temp_basal_stopped_by_pump))
        } else {
            failed = true
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set temp basal stop result: $result FAILED!!!")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_temp_basal_stop_failed))
        }
    }
}