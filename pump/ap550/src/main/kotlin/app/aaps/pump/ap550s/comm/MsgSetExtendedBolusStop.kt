package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.R
import kotlinx.coroutines.launch

class MsgSetExtendedBolusStop(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0406)
        aapsLogger.debug(LTag.PUMPBTCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result == 1){
            failed = false
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus stop result: $result")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_extended_bolus_stopped_by_aaps))
        }else if(result==2){
            failed = false
            scope.launch { commandQueue.cancelExtended() }
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus stop result: $result")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_extended_bolus_stopped_by_pump))
        }else{
            failed = true
            aapsLogger.debug(LTag.PUMPBTCOMM, "Set extended bolus stop result: $result FAILED!!!")
            ap550Pump.scanStatusRecord(rh.gs(R.string.ap550_extended_bolus_stop_failed))
        }
    }
}