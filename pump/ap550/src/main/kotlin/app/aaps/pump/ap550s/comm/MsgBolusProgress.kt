package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.pump.ap550s.R
import app.aaps.pump.ap550s.events.EventBolusChange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.min

class MsgBolusProgress(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0202)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val deliveredInsulin = ap550Pump.bolusAmountToBeDelivered - intFromBuff(bytes, 0, 2) / 100.0
        ap550Pump.bolusProgressLastTimeStamp = System.currentTimeMillis()
        val percent = min((deliveredInsulin / ap550Pump.bolusAmountToBeDelivered * 100).toInt(), 100)
        if (percent == 100) {
            ap550Pump.bolusStopped = true
            ap550Pump.bolusStopForced = true
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Delivered insulin so far: $deliveredInsulin, progress:" + rh.gs(R.string.bolus_delivering, deliveredInsulin))
        // Report into the core-controlled progress state: the progress dialog and the deliverTreatment
        // success check both read bolusProgressData, which nothing else updates for this driver
        // (same pattern as DanaRS's NOTIFY__DELIVERY_RATE_DISPLAY).
        bolusProgressData.updateProgress(PumpInsulin(deliveredInsulin))
        rxBus.send(EventBolusChange())
    }
}