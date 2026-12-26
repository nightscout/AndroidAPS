package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventBolusChange
import app.aaps.pump.ap550s.R

class MsgBolusStop(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0101)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "Messsage received")
        ap550Pump.bolusStopped = true
        if (!ap550Pump.bolusStopForced) {
//            ap550Pump.bolusingTreatment?.insulin = ap550Pump.bolusAmountToBeDelivered   不能使用这行代码，否则在泵上停止时，AAPS显示为需要打的剂量，而不是真实的剂量
            aapsLogger.debug(LTag.PUMPCOMM, rh.gs(R.string.overview_bolusprogress_delivered))
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, rh.gs(R.string.overview_bolusprogress_stoped))
        }
        rxBus.send(EventBolusChange())
    }
}