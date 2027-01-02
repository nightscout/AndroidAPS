package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.R
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel

class MsgSetTime(
    deps: Ap550MessageDeps,
    time: Long
) : MessageBase(deps) {

    init {
        setCommand(0x330a)
        addParamDateTimeReversed(time)
        aapsLogger.debug(LTag.PUMPCOMM, "New message: time:" + dateUtil.dateAndTimeString(time))
    }

    override fun handleMessage(bytes: ByteArray) {
        val result = intFromBuff(bytes, 0, 1)
        failed = result != 0
        if(failed){
//            notificationManager.post(NotificationId.Notification.INSIGHT_DATE_TIME_UPDATED, rh.gs(R.string.pump_time_updated), NotificationLevel.URGENT)
            ap550Pump.scanStatusRecord(rh.gs(R.string.pump_time_updated_failed))
        }else{
//            notificationManager.dismiss(NotificationId.INSIGHT_DATE_TIME_UPDATED)
            ap550Pump.scanStatusRecord(rh.gs(R.string.pump_time_updated))
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Result of setting time: $result")
    }
}