package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.AP550Pump

class MsgSettingProfileRatiosAll(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x320D)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        if (ap550Pump.units == AP550Pump.UNITS_MGDL) {
            ap550Pump.morningCIR = intFromBuff(bytes, 0, 2)
            ap550Pump.morningCF = intFromBuff(bytes, 2, 2).toDouble()
            ap550Pump.afternoonCIR = intFromBuff(bytes, 4, 2)
            ap550Pump.afternoonCF = intFromBuff(bytes, 6, 2).toDouble()
            ap550Pump.eveningCIR = intFromBuff(bytes, 8, 2)
            ap550Pump.eveningCF = intFromBuff(bytes, 10, 2).toDouble()
            ap550Pump.nightCIR = intFromBuff(bytes, 12, 2)
            ap550Pump.nightCF = intFromBuff(bytes, 14, 2).toDouble()
        } else {
            ap550Pump.morningCIR = intFromBuff(bytes, 0, 2)
            ap550Pump.morningCF = intFromBuff(bytes, 2, 2) / 100.0
            ap550Pump.afternoonCIR = intFromBuff(bytes, 4, 2)
            ap550Pump.afternoonCF = intFromBuff(bytes, 6, 2) / 100.0
            ap550Pump.eveningCIR = intFromBuff(bytes, 8, 2)
            ap550Pump.eveningCF = intFromBuff(bytes, 10, 2) / 100.0
            ap550Pump.nightCIR = intFromBuff(bytes, 12, 2)
            ap550Pump.nightCF = intFromBuff(bytes, 14, 2) / 100.0
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Pump units: " + if (ap550Pump.units == AP550Pump.UNITS_MGDL) "MGDL" else "MMOL")
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump morning CIR: " + ap550Pump.morningCIR)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump morning CF: " + ap550Pump.morningCF)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump afternoon CIR: " + ap550Pump.afternoonCIR)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump afternoon CF: " + ap550Pump.afternoonCF)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump evening CIR: " + ap550Pump.eveningCIR)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump evening CF: " + ap550Pump.eveningCF)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump night CIR: " + ap550Pump.nightCIR)
        aapsLogger.debug(LTag.PUMPCOMM, "Current pump night CF: " + ap550Pump.nightCF)
    }
}