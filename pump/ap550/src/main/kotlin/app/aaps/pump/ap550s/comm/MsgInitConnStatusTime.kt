package app.aaps.pump.ap550s.comm

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.logging.LTag
import kotlinx.coroutines.launch
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.pump.ap550s.R


class MsgInitConnStatusTime(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0301)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        if (bytes.size - 10 < 10) {
            notificationManager.post(NotificationId.WRONG_DRIVER, rh.gs(R.string.pumpdrivercorrected), NotificationLevel.NORMAL)
            ap550PumpPlugin.disconnect("Wrong Model")
            aapsLogger.debug(LTag.PUMPCOMM, "Wrong model selected. Switching to export DanaR")
            ap550PumpPlugin.setPluginEnabled(PluginType.PUMP, false)
            ap550PumpPlugin.setPluginEnabled(PluginType.PUMP, true)
            ap550Pump.reset() // mark not initialized
            //If profile coming from pump, switch it as well
            configBuilder.storeSettings("ChangingKoreanDanaDriver")
            scope.launch { commandQueue.readStatus("PumpDriverChange") } // force new connection
            return
        }
        val time = dateTimeSecFromBuff(bytes, 0)
        val versionCode1 = intFromBuff(bytes, 6, 1)
        val versionCode2 = intFromBuff(bytes, 7, 1)
        val versionCode3 = intFromBuff(bytes, 8, 1)
        val versionCode4 = intFromBuff(bytes, 9, 1)
        ap550Pump.pumpVersionCode1 = versionCode1
        ap550Pump.pumpVersionCode2 = versionCode2

        if(ap550Pump.pumpVersionCode1 == 0 || ap550Pump.pumpVersionCode1 == 21){
            ap550PumpPlugin.pumpDescription.maxTempPercent = 200
        }else if(ap550Pump.pumpVersionCode1 >= 22){
            ap550PumpPlugin.pumpDescription.maxTempPercent = 300
        }

        aapsLogger.debug(LTag.PUMPCOMM, "Pump time: " + dateUtil.dateAndTimeString(time))
        aapsLogger.debug(LTag.PUMPCOMM, "Version code1: $versionCode1")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code2: $versionCode2")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code3: $versionCode3")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code4: $versionCode4")
        aapsLogger.debug(LTag.PUMPCOMM, "MsgInitConnStatusTime Version: ${ap550Pump.pumpVersionCode1}${ap550Pump.pumpVersionCode2}")
    }
}