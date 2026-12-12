package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgSetUserOptions(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x330B)
        if (ap550Pump.userOptionsFrompump == null) {
            // No options set -> Exiting
            aapsLogger.debug(LTag.PUMPCOMM, "NO USER OPTIONS LOADED EXITING!")
        } else {
            ap550Pump.userOptionsFrompump!![0] = if( ap550Pump.timeDisplayType24) 0.toByte() else 1.toByte()
            ap550Pump.userOptionsFrompump!![1] = if (ap550Pump.buttonScrollOnOff) 1.toByte() else 0.toByte()
            ap550Pump.userOptionsFrompump!![2] = ap550Pump.beepAndAlarm.toByte()
            ap550Pump.userOptionsFrompump!![3] = ap550Pump.lcdOnTimeSec.toByte()
            ap550Pump.userOptionsFrompump!![4] = ap550Pump.backlightOnTimeSec.toByte()
            ap550Pump.userOptionsFrompump!![5] = ap550Pump.selectedLanguage.toByte()
            ap550Pump.userOptionsFrompump!![8] = ap550Pump.units.toByte()
            ap550Pump.userOptionsFrompump!![9] = ap550Pump.shutdownHour.toByte()
            ap550Pump.userOptionsFrompump!![27] = ap550Pump.lowReservoirRate.toByte()
            for (element in ap550Pump.userOptionsFrompump!!) {
                addParamByte(element)
            }
            aapsLogger.debug(LTag.PUMPCOMM, "New message")
        }
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result != 1) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "Setting user options: $result FAILED!!!")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "Setting user options: $result")
        }
    }
}