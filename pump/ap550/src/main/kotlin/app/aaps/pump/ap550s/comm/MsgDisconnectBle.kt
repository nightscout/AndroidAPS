package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgDisconnectBle (
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0501)
        aapsLogger.debug(LTag.PUMPCOMM, "New message MsgDisconnectBle")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "BLE disconnected")
    }
}