package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventLastBolus

class MsgStatus(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x020B)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.dailyTotalUnits = intFromBuff(bytes, 0, 3) / 750.0
        ap550Pump.isExtendedInProgress = intFromBuff(bytes, 3, 1) == 1
        ap550Pump.extendedBolusMinutes = intFromBuff(bytes, 4, 2)
        ap550Pump.extendedBolusAmount = intFromBuff(bytes, 6, 2) / 100.0
        val lastBolusAmount = intFromBuff(bytes, 13, 2) / 1000.0
        if (lastBolusAmount != 0.0) {
            ap550Pump.lastBolusTime = dateTimeFromBuff(bytes, 8)
            ap550Pump.lastBolusAmount = lastBolusAmount
        }
        ap550Pump.iob = intFromBuff(bytes, 15, 2) / 100.0
        aapsLogger.debug(LTag.PUMPCOMM, "Daily total: " + ap550Pump.dailyTotalUnits)
        aapsLogger.debug(LTag.PUMPCOMM, "Is extended bolus running: " + ap550Pump.isExtendedInProgress)
        aapsLogger.debug(LTag.PUMPCOMM, "Extended bolus min: " + ap550Pump.extendedBolusMinutes)
        aapsLogger.debug(LTag.PUMPCOMM, "Extended bolus amount: " + ap550Pump.extendedBolusAmount)
        aapsLogger.debug(LTag.PUMPCOMM, "Last bolus time: " + ap550Pump.lastBolusTime)
        aapsLogger.debug(LTag.PUMPCOMM, "ap550Pump.lastBolusAmount: " + ap550Pump.lastBolusAmount)
        aapsLogger.debug(LTag.PUMPCOMM, "IOB: " + ap550Pump.iob)
        rxBus.send(EventLastBolus())
    }
}