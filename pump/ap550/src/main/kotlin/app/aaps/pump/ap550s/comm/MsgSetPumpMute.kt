package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgSetPumpMute(
    deps: Ap550MessageDeps,
    mute: Int
) : MessageBase(deps) {

    init {
        setCommand(0x0A0A)
        addParamByte(mute.toByte())
        if (mute == 0) {
            aapsLogger.debug(LTag.PUMPCOMM, "解除静音命令")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "设置静音命令")
        }
        addParamByte(0)
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到设置/解除静音的回复")
    }
}