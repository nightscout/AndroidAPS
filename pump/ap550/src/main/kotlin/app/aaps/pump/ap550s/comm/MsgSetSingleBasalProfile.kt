package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.events.EventBumpProfileSetOk
import app.aaps.pump.ap550s.events.EventCurrentBasalChange
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import kotlin.math.roundToInt

class MsgSetSingleBasalProfile(
    deps: Ap550MessageDeps,
    values: Array<Double>
) : MessageBase(deps) {

    var isreceived = false

    // index 0-3
    init {
        setCommand(0x3302)
        for (i in 0..23) {
            addParamInt((values[i] * 100).roundToInt())
        }
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        if (result != 0) {
            failed = true
            isreceived = true
            aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile result: $result FAILED!!!")
            // val reportFail = Notification(Notification.PROFILE_SET_FAILED, rh.gs(R.string.profile_set_failed), Notification.URGENT)
            // rxBus.send(EventNewNotification(reportFail))
//            uiInteraction.addNotification(Notification.PROFILE_SET_FAILED, rh.gs(R.string.profile_set_failed), Notification.URGENT)
        } else {
            failed = false
            isreceived = true
            aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile result: $result")
            // The write went through: the pump now has the profile AAPS wants. Only a successful
            // write clears the mismatch flag, never a pump read, so it cannot be cleared by a pump
            // that merely reports "no mismatch" because it never had the profile.
            preferences.put(Ap550BooleanNonKey.BasalProfileMismatch, false)
            // val reportOK = Notification(Notification.PROFILE_SET_OK, rh.gs(app.aaps.core.ui.R.string.profile_set_ok), Notification.INFO, 60)
            // rxBus.send(EventNewNotification(reportOK))
            notificationManager.post(NotificationId.PROFILE_SET_OK, rh.gs(app.aaps.core.ui.R.string.profile_set_ok), NotificationLevel.INFO, validMinutes = 60)
            rxBus.send(EventBumpProfileSetOk())
//            OKDialog.show(context, "配置文件", rh.gs(app.aaps.core.ui.R.string.profile_set_ok))
//            ToastUtils.okToast(context, rh.gs(app.aaps.core.ui.R.string.profile_set_ok))
            rxBus.send(EventCurrentBasalChange())
        }
    }

    override fun handleMessageNotReceived() {
        isreceived = false
        failed = true
        aapsLogger.debug(LTag.PUMPCOMM, "Set basal profile result: NOT RECEIVED!!!")
    }
}