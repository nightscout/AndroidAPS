package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.R

// import info.nightscout.androidaps.plugins.general.overview.events.EventDismissNotification
// import info.nightscout.androidaps.plugins.general.overview.events.EventNewNotification
// import info.nightscout.androidaps.plugins.general.overview.notifications.Notification

class MsgInitConnStatusOption(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0304)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        //val status1224Clock = intFromBuff(bytes, 0, 1)
        //val isStatusButtonScroll = intFromBuff(bytes, 1, 1)
        //val soundVibration = intFromBuff(bytes, 2, 1)
        //val glucoseUnit = intFromBuff(bytes, 3, 1)
        //val lcdTimeout = intFromBuff(bytes, 4, 1)
        //val backlightgTimeout = intFromBuff(bytes, 5, 1)
        //val languageOption = intFromBuff(bytes, 6, 1)
        //val lowReservoirAlarmBoundary = intFromBuff(bytes, 7, 1)
        //int none = intFromBuff(bytes, 8, 1);
        if (bytes.size >= 21) {
            failed = false
            ap550Pump.password = intFromBuff(bytes, 9, 2) xor 0x3463
            aapsLogger.debug(LTag.PUMPCOMM, "Pump password: " + ap550Pump.password)
        } else {
            failed = true
        }
        if (!ap550Pump.isPasswordOK) {
            notificationManager.post(NotificationId.WRONG_PUMP_PASSWORD, rh.gs(R.string.wrongpumppassword), NotificationLevel.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.WRONG_PUMP_PASSWORD)
        }
        // This is last message of initial sequence
        activePlugin.activePump.finishHandshaking()
    }
}