package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventMaxValue

class MsgSettingMaxValues(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3205)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.maxBolus = intFromBuff(bytes, 0, 2) / 100.0
        ap550Pump.maxBasal = intFromBuff(bytes, 2, 2) / 100.0
        ap550Pump.maxDailyTotalUnits = intFromBuff(bytes, 4, 2) / 100
        rxBus.send(EventMaxValue())
        aapsLogger.debug(LTag.PUMPCOMM, "Max bolus: " + ap550Pump.maxBolus)
        aapsLogger.debug(LTag.PUMPCOMM, "Max basal: " + ap550Pump.maxBasal)
        aapsLogger.debug(LTag.PUMPCOMM, "Total daily max units: " + ap550Pump.maxDailyTotalUnits)
    }
}