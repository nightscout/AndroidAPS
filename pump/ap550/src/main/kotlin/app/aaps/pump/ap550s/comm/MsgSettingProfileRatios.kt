package app.aaps.pump.ap550s.comm

import app.aaps.pump.ap550s.AP550Pump
import app.aaps.core.interfaces.logging.LTag

class MsgSettingProfileRatios(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3204)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        if (ap550Pump.units == AP550Pump.UNITS_MGDL) {
            ap550Pump.currentCIR = intFromBuff(bytes, 0, 2) / 1.0
            ap550Pump.currentCF = intFromBuff(bytes, 2, 2).toDouble()
            ap550Pump.currentAI = intFromBuff(bytes, 4, 2) / 100.0
            ap550Pump.currentTargetLow = intFromBuff(bytes, 6, 2) / 10.0
            ap550Pump.currentTargetHigh = intFromBuff(bytes, 8, 2) / 10.0
            ap550Pump.currentDia = intFromBuff(bytes, 10, 1) / 10.0
            ap550Pump.currentAIDR = intFromBuff(bytes, 11, 1)
        } else {
            ap550Pump.currentCIR = intFromBuff(bytes, 0, 2) / 10.0
            ap550Pump.currentCF = intFromBuff(bytes, 2, 2) / 10.0
            ap550Pump.currentAI = intFromBuff(bytes, 4, 2) / 100.0
            ap550Pump.currentTargetLow = intFromBuff(bytes, 6, 2) / 10.0
            ap550Pump.currentTargetHigh = intFromBuff(bytes, 8, 2) / 10.0
            ap550Pump.currentDia = intFromBuff(bytes, 10, 1) / 10.0
            ap550Pump.currentAIDR = intFromBuff(bytes, 11, 1)
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Pump units (saved): " + if (ap550Pump.units == AP550Pump.UNITS_MGDL) "MGDL" else "MMOL")
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump CIR: " + ap550Pump.currentCIR)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump CF: " + ap550Pump.currentCF)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump AI: " + ap550Pump.currentAI)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump target low: " + ap550Pump.currentTargetLow)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump target high: " + ap550Pump.currentTargetHigh)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump target DIA: " + ap550Pump.currentDia)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump AIDR: " + ap550Pump.currentAIDR)
    }
}