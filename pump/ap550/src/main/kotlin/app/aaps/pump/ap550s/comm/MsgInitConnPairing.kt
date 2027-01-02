package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag

class MsgInitConnPairing(
    deps: Ap550MessageDeps,
    pairingCode : Int
) : MessageBase(deps) {

    init {
        setCommand(0x1010)
        addParamPairingCode(pairingCode)
        aapsLogger.debug(LTag.PUMPCOMM, "MsgInitConnPairing New message pairingCode = $pairingCode")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "MsgInitConnPairing")
        ap550Pump.initPair = false
        if(bytes.isNotEmpty()){
            ap550Pump.initPair = true
        }
    }

}