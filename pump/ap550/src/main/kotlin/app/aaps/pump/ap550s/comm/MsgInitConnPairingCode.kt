package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import kotlinx.coroutines.launch
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.pump.ap550s.events.EventUISPumpStatusChanged
import app.aaps.pump.ap550s.R

class MsgInitConnPairingCode(
    deps: Ap550MessageDeps,
    pairingCode: Int
) : MessageBase(deps) {

    init {
        setCommand(0x3010)
        addParamPairingCode(pairingCode)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "MsgInitConnPairingCode")
        val result = intFromBuff(bytes, 0, 1)
        if (result == 1) {
            ap550Pump.paired = true
            ap550Pump.pairCodeResult = result
            aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is success, time = " + ap550Pump.pairCodeResult)
            if (!commandQueue.statusInQueue()) {
                // Fire-and-forget: handleMessage runs on the BLE callback thread, blocking here
                // would deadlock the whole GATT client (the reply queues behind this handler).
                scope.launch { commandQueue.readStatus("pair success read status") }
                aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is success, need to read status")
            }
            else {
                aapsLogger.debug(LTag.PUMPBTCOMM, "read status is in commandqueue, remove it")
                commandQueue.cancelReadStatus()
                scope.launch { commandQueue.readStatus("pair success read status") }
                aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is success, need to read status")
            }
            // 泵连接成功，取消显示“连接失败”通知
            aapsLogger.debug(LTag.PUMPBTCOMM, "MsgInitConnPairingCode-取消显示“连接失败”通知")
            notificationManager.dismiss(NotificationId.PUMP_UNREACHABLE)

        } else if (result == 2) {
            ap550Pump.paired = false
            ap550Pump.pairCodeResult = result
            aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is failed, input pairing code error time = " + ap550Pump.pairCodeResult)
        } else if (result == 3) {
            ap550Pump.paired = false
            ap550Pump.pairCodeResult = result
            aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is failed, input pairing code error time = " + ap550Pump.pairCodeResult)
        } else {
            ap550Pump.paired = false
            ap550Pump.pairCodeResult = result
            aapsLogger.debug(LTag.PUMPBTCOMM, "pairing is failed, input pairing code error time = " + ap550Pump.pairCodeResult + ", error is unknown");
        }

    }

}