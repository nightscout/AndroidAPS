package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventDosageChange

class MsgStatusBasic(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x020A)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val currentBasal = intFromBuff(bytes, 0, 2) / 100.0
        val batteryRemaining = intFromBuff(bytes, 2, 1)
        val reservoirRemainingUnits = intFromBuff(bytes, 3, 3) / 750.0
        val dailyTotalUnits = intFromBuff(bytes, 6, 3) / 750.0
        val maxDailyTotalUnits = intFromBuff(bytes, 9, 2) / 100
        ap550Pump.dailyTotalUnits = dailyTotalUnits
        ap550Pump.maxDailyTotalUnits = maxDailyTotalUnits
        ap550Pump.reservoirRemainingUnits = reservoirRemainingUnits
        ap550Pump.currentBasal = currentBasal
        ap550Pump.batteryRemaining = batteryRemaining
        rxBus.send(EventDosageChange())
        aapsLogger.debug(LTag.PUMPCOMM, "Daily total units: $dailyTotalUnits")
        aapsLogger.debug(LTag.PUMPCOMM, "Max daily total units: $maxDailyTotalUnits")
        aapsLogger.debug(LTag.PUMPCOMM, "Reservoir remaining units: $reservoirRemainingUnits")
        aapsLogger.debug(LTag.PUMPCOMM, "Current basal: $currentBasal")
        aapsLogger.debug(LTag.PUMPCOMM, "Battery remaining: $batteryRemaining")
    }
}