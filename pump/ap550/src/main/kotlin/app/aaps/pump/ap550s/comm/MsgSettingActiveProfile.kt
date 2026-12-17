package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgSettingActiveProfile(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x320C)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.activeProfile = intFromBuff(bytes, 0, 1)
        aapsLogger.debug(LTag.PUMPCOMM, "Active profile number: " + ap550Pump.activeProfile)
    }

}