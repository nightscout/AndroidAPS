package app.aaps.pump.ap550s.comm

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.service.AP550ExecutionService

class MsgConnectAuthTimeOut (
    deps: Ap550MessageDeps,
) : MessageBase(deps) {

    init {
        setCommand(0x1111)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "MsgConnectAuthTimeOut")
        val result = intFromBuff(bytes, 0, 1)
        if (result == 3) {
            aapsLogger.debug(LTag.PUMPCOMM, "Bluetooth wait timeout")
            sendBroadcastMessage(AP550ExecutionService.BLUETOOTH_INTENT_ACTION_CONNECT_TIME_OUT, context)
        }
    }

    private fun sendBroadcastMessage(message: String?, context: Context?) {
        val intent = Intent(message)
        LocalBroadcastManager.getInstance(context!!).sendBroadcast(intent)
    }

}