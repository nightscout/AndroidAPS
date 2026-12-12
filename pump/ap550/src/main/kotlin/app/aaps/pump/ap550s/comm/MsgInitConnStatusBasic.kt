package app.aaps.pump.ap550s.comm

import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.logging.LTag
import kotlinx.coroutines.runBlocking
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.pump.ap550s.R
import app.aaps.pump.ap550s.events.EventPumpSuspendedChange

class MsgInitConnStatusBasic(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0303)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        if (bytes.size - 10 > 6) {
            return
        }
        val tempPumpSuspended = ap550Pump.pumpSuspended
        ap550Pump.pumpSuspended = intFromBuff(bytes, 0, 1) == 1
        val isUtilityEnable = intFromBuff(bytes, 1, 1) // 用于提示泵电池电量低于1300mV
        ap550Pump.isEasyModeEnabled = intFromBuff(bytes, 2, 1) == 1
        val easyUIMode = intFromBuff(bytes, 3, 1) // 用于同步泵上方波大剂量开关状态
        ap550Pump.password = intFromBuff(bytes, 4, 2) xor 0x3463
        aapsLogger.debug(LTag.PUMPCOMM, "isStatusSuspendOn: " + ap550Pump.pumpSuspended)
        aapsLogger.debug(LTag.PUMPCOMM, "isUtilityEnable: $isUtilityEnable")
        aapsLogger.debug(LTag.PUMPCOMM, "Is EasyUI Enabled: " + ap550Pump.isEasyModeEnabled)
        aapsLogger.debug(LTag.PUMPCOMM, "easyUIMode: $easyUIMode")
        aapsLogger.debug(LTag.PUMPCOMM, "Pump password: " + ap550Pump.password)
        if(tempPumpSuspended != ap550Pump.pumpSuspended){
            val isAAPSStop = (System.currentTimeMillis() - ap550Pump.AAPSStopButtomTime <= 3000)
            val isAAPSResume = (System.currentTimeMillis() - ap550Pump.AAPSResumeButtomTime <= 3000)
            aapsLogger.debug(LTag.PUMPCOMM, "AAPSStopButtomTime: ${ap550Pump.AAPSStopButtomTime}" + " isAAPSStop: $isAAPSStop" + " AAPSResumeButtomTime: ${ap550Pump.AAPSResumeButtomTime}" + " isAAPSResume: $isAAPSResume")
            if (ap550Pump.pumpVersionString == (context.getString(R.string.ap550_version_before_DCN18)) || ap550Pump.pumpVersionString == "2300") {
                if (ap550Pump.pumpSuspended && !isAAPSStop) {
                    ap550Pump.pumpType().let {
                        ap550Pump.serialNumber.let { it1 ->
runBlocking {
                                pumpSync.insertTherapyEventIfNewWithTimestamp(
                                                                timestamp = dateUtil.now(),
                                                                type = TE.Type.PUMP_SUSPENDED,
                                                                note = "PUMP",
                                                                pumpId = null,
                                                                pumpType = it,
                                                                pumpSerial = it1
                                                            )
                            }
                        }
                    }
                } else if (ap550Pump.pumpSuspended && isAAPSStop) {
                    ap550Pump.pumpType().let {
                        ap550Pump.serialNumber.let { it1 ->
runBlocking {
                                pumpSync.insertTherapyEventIfNewWithTimestamp(
                                                                timestamp = dateUtil.now(),
                                                                type = TE.Type.PUMP_SUSPENDED,
                                                                note = "AAPS",
                                                                pumpId = null,
                                                                pumpType = it,
                                                                pumpSerial = it1
                                                            )
                            }
                        }
                    }
                    ap550Pump.AAPSStopButtomTime = 0
                } else if (!ap550Pump.pumpSuspended && !isAAPSResume) {
                    ap550Pump.pumpType().let {
                        ap550Pump.serialNumber.let { it1 ->
runBlocking {
                                pumpSync.insertTherapyEventIfNewWithTimestamp(
                                                                timestamp = dateUtil.now(),
                                                                type = TE.Type.PUMP_RESUMED,
                                                                note = "PUMP",
                                                                pumpId = null,
                                                                pumpType = it,
                                                                pumpSerial = it1
                                                            )
                            }
                        }
                    }
                } else if (!ap550Pump.pumpSuspended && isAAPSResume) {
                    ap550Pump.pumpType().let {
                        ap550Pump.serialNumber.let { it1 ->
runBlocking {
                                pumpSync.insertTherapyEventIfNewWithTimestamp(
                                                                timestamp = dateUtil.now(),
                                                                type = TE.Type.PUMP_RESUMED,
                                                                note = "AAPS",
                                                                pumpId = null,
                                                                pumpType = it,
                                                                pumpSerial = it1
                                                            )
                            }
                        }
                    }
                    ap550Pump.AAPSResumeButtomTime = 0
                }
            }
            rxBus.send(EventPumpSuspendedChange(ap550Pump.pumpSuspended))
            // The loop listens for EventPumpStatusChanged to reconcile the running mode at once
            // (see LoopPlugin). Without it a suspend/resume done on the pump itself would only reach
            // the home screen at the next loop run, because no command ran that could send the event.
            // CONNECTED: the link is up, and it cannot be mistaken for a reconnect-in-progress notice.
            rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
        }
        if (ap550Pump.isEasyModeEnabled) {
            notificationManager.post(NotificationId.EASY_MODE_ENABLED, rh.gs(R.string.ap550_disableeasymode), NotificationLevel.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.EASY_MODE_ENABLED)
        }
        if (!ap550Pump.isPasswordOK) {
            notificationManager.post(NotificationId.WRONG_PUMP_PASSWORD, rh.gs(R.string.wrongpumppassword), NotificationLevel.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.WRONG_PUMP_PASSWORD)
        }
    }
}