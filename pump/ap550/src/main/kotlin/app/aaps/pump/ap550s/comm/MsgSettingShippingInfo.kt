package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgSettingShippingInfo(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3207)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        // ap550Pump.serialNumber = stringFromBuff(bytes, 0, 10).replace("\\u0000".toRegex(), "")
        ap550Pump.serialNumber = ap550Pump.sn_for_pair
        ap550Pump.shippingDate = dateFromBuff(bytes, 10)
        ap550Pump.shippingCountry = asciiStringFromBuff(bytes, 13, 3)
        aapsLogger.debug(LTag.PUMPCOMM, "Serial number: " + ap550Pump.serialNumber)
        aapsLogger.debug(LTag.PUMPCOMM, "Shipping date: " + ap550Pump.shippingDate)
        aapsLogger.debug(LTag.PUMPCOMM, "Shipping country: " + ap550Pump.shippingCountry)
    }
}