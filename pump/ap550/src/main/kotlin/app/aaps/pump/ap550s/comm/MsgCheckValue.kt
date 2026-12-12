package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgCheckValue (
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0xF0F1)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.isNewPump = true
        aapsLogger.debug(LTag.PUMPCOMM, "New firmware confirmed")
        ap550Pump.hwModel = intFromBuff(bytes, 0, 1)
        ap550Pump.protocol = intFromBuff(bytes, 1, 1)
        ap550Pump.productCode = intFromBuff(bytes, 2, 1)
        aapsLogger.debug(LTag.PUMPCOMM, "Model: " + String.format("%02X ", ap550Pump.hwModel))
        aapsLogger.debug(LTag.PUMPCOMM, "Protocol: " + String.format("%02X ", ap550Pump.protocol))
        aapsLogger.debug(LTag.PUMPCOMM, "Product Code: " + String.format("%02X ", ap550Pump.productCode))
    }
}