package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgHostId(
    deps: Ap550MessageDeps
) : MessageBase(deps) {


    init {
        setCommand(0x0A03)
        addParamAndroidId(ap550PumpPlugin.getAndroidId())
        aapsLogger.debug(LTag.PUMPCOMM, "发送手机的androidId")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到发送androidId命令回复")

    }

}