package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import kotlinx.coroutines.runBlocking
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.R
import java.util.*

class MsgSettingBasal(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3202)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.pumpProfiles = Array(4) { Array(48) { 0.0 } }
        for (index in 0..23) {
            var basal = intFromBuff(bytes, 2 * index, 2) / 100.0
            if (basal < ap550PumpPlugin.pumpDescription.basalMinimumRate) basal = 0.0
//            if (basal > ap550Pump.maxBasal) basal = ap550Pump.maxBasal
            ap550Pump.pumpProfiles!![ap550Pump.activeProfile][index] = basal
        }
        var flag = intFromBuff(bytes, 2 * 24, 1)
        var currentBasal = intFromBuff(bytes, 2 * 24+2, 2)
        ap550Pump.currentBasal = currentBasal / 1000.0
        if(flag==1) {     // AAPS与泵上基础率不一致
            // The pump tells us its profile no longer matches. Remember it, so the next profile
            // set is not skipped by isThisProfileSet even if the cached profile still looks equal.
            preferences.put(Ap550BooleanNonKey.BasalProfileMismatch, true)
            aapsLogger.debug(LTag.PUMP, "Test_Basal_Setting: flag=${flag}, currentBasal=${currentBasal}, basal=${ap550Pump.currentBasal}")
            val basal_profile_errorstring = context.getString(R.string.profile_basal_dismatch, ap550Pump.currentBasal)
            notificationManager.post(NotificationId.FAILED_UPDATE_PROFILE, basal_profile_errorstring, NotificationLevel.URGENT)
            // ToastUtils.errorToast(context, basal_profile_errorstring)
            runBlocking {
                pumpSync.insertAnnouncement(basal_profile_errorstring, pumpId = null, pumpType = ap550Pump.pumpType(), pumpSerial = ap550Pump.serialNumber)
            }

        }else{
            aapsLogger.debug(LTag.PUMP, "Test_Basal_Setting: flag=${flag}, currentBasal=${currentBasal}, basal=${ap550Pump.currentBasal}")
            notificationManager.dismiss(NotificationId.FAILED_UPDATE_PROFILE)
        }

        for (index in 0..23)
            aapsLogger.debug(LTag.PUMPCOMM, "Basal " + String.format(Locale.ENGLISH, "%02d", index) + "h: " + ap550Pump.pumpProfiles!![ap550Pump.activeProfile][index])
    }
}