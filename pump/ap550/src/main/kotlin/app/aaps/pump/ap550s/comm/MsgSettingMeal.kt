package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.R

class MsgSettingMeal(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3203)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.basalStep = intFromBuff(bytes, 0, 1) / 100.0 / 2
        ap550Pump.bolusStep = intFromBuff(bytes, 1, 1) / 100.0
        val bolusEnabled = intFromBuff(bytes, 2, 1) == 1
        val melodyTime = intFromBuff(bytes, 3, 1)
        val blockTime = intFromBuff(bytes, 4, 1)
        ap550Pump.isConfigUD = intFromBuff(bytes, 5, 1) == 1
        aapsLogger.debug(LTag.PUMPCOMM, "Basal step: " + ap550Pump.basalStep)
        aapsLogger.debug(LTag.PUMPCOMM, "Bolus step: " + ap550Pump.bolusStep)
        aapsLogger.debug(LTag.PUMPCOMM, "Bolus enabled: $bolusEnabled")
        aapsLogger.debug(LTag.PUMPCOMM, "Melody time: $melodyTime")
        aapsLogger.debug(LTag.PUMPCOMM, "Block time: $blockTime")
        aapsLogger.debug(LTag.PUMPCOMM, "Is Config U/d: " + ap550Pump.isConfigUD)
        // DanaRKorean is not possible to set to 0.01 but it works when controlled from AAPS
        /*if (ap550PumpPlugin.isEnabled(PluginType.PUMP)) {
            ap550Pump.basalStep = 0.01
        }
        if (ap550Pump.basalStep != 0.01) {
            notificationManager.post(NotificationId.WRONGBASALSTEP, rh.gs(R.string.ap550_set_basal_step001), NotificationLevel.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.WRONGBASALSTEP)
        }*/
        if (ap550Pump.isConfigUD) {
            notificationManager.post(NotificationId.UD_MODE_ENABLED, rh.gs(R.string.ap550_switch_touch_mode), NotificationLevel.URGENT)
            // uiInteraction.addNotification(Notification.UD_MODE_ENABLED, rh.gs(R.string.ap550_switch_touch_mode), Notification.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.UD_MODE_ENABLED)
        }
    }
}