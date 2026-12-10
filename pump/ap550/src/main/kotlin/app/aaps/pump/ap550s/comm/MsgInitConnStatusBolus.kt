package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.R

// import info.nightscout.androidaps.plugins.general.overview.events.EventDismissNotification
// import info.nightscout.androidaps.plugins.general.overview.events.EventNewNotification
// import info.nightscout.androidaps.plugins.general.overview.notifications.Notification

class MsgInitConnStatusBolus(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0302)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        if (bytes.size - 10 < 13) {
            return
        }
        val bolusConfig = intFromBuff(bytes, 0, 1)
        ap550Pump.isExtendedBolusEnabled = bolusConfig and 0x01 != 0
        ap550Pump.bolusStep = intFromBuff(bytes, 1, 1) / 100.0
        ap550Pump.maxBolus = intFromBuff(bytes, 2, 2) / 100.0
        //int bolusRate = intFromBuff(bytes, 4, 8);
        val deliveryStatus = intFromBuff(bytes, 12, 1)
        aapsLogger.debug(LTag.PUMPCOMM, "Is Extended bolus enabled: " + ap550Pump.isExtendedBolusEnabled)
        aapsLogger.debug(LTag.PUMPCOMM, "Bolus increment: " + ap550Pump.bolusStep)
        aapsLogger.debug(LTag.PUMPCOMM, "Bolus max: " + ap550Pump.maxBolus)
        aapsLogger.debug(LTag.PUMPCOMM, "Delivery status: $deliveryStatus")
        if (!ap550Pump.isExtendedBolusEnabled) {
            notificationManager.post(NotificationId.EXTENDED_BOLUS_DISABLED, rh.gs(R.string.ap550_enableextendedbolus), NotificationLevel.URGENT)
        } else {
            notificationManager.dismiss(NotificationId.EXTENDED_BOLUS_DISABLED)
        }
        // This is last message of initial sequence
        activePlugin.activePump.finishHandshaking()
    }
}