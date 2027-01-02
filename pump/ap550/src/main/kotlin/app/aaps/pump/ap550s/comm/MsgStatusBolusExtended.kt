package app.aaps.pump.ap550s.comm

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import kotlin.math.abs
import kotlin.math.floor

class MsgStatusBolusExtended(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0207)
        aapsLogger.debug(LTag.PUMPBTCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val isExtendedInProgress = intFromBuff(bytes, 0, 1) == 1
        val extendedBolusHalfHours = intFromBuff(bytes, 1, 1)
        val extendedBolusMinutes = extendedBolusHalfHours * 30L
        val extendedBolusAmount = intFromBuff(bytes, 2, 2) / 100.0
        val extendedBolusSoFarInSecs = intFromBuff(bytes, 4, 3)
        // This is available only on korean, but not needed now
//        int extendedBolusDeliveryPulse = intFromBuff(bytes, 7, 2);
//        int isEasyUIUserSleep = intFromBuff(bytes, 9, 1);
        
        val extendedBolusSoFarInMinutes = extendedBolusSoFarInSecs / 60
        val extendedBolusAbsoluteRate = if (isExtendedInProgress) extendedBolusAmount / extendedBolusMinutes * 60 else 0.0
        val extendedBolusStart = if (isExtendedInProgress) getDateFromSecAgo(extendedBolusSoFarInSecs) else 0
        val extendedBolusRemainingMinutes = extendedBolusMinutes - extendedBolusSoFarInMinutes
        
        if (isExtendedInProgress && !isWithin3Sec(extendedBolusStart)) {
            ap550Pump.extendedBolusDuration = T.mins(extendedBolusMinutes).msecs()
            ap550Pump.extendedBolusAmount = extendedBolusAmount
            ap550Pump.extendedBolusStart = extendedBolusStart
            ap550Pump.isExtendedInProgress = true
            aapsLogger.debug(LTag.PUMPBTCOMM, "New extended bolus detected")
        } else if (!isExtendedInProgress) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus stopped. Previous state: ${ap550Pump.isExtendedInProgress}")
            // 查询结果，没有正在执行的扩展大剂量，初始化数据
            ap550Pump.extendedBolusDuration = 0
            ap550Pump.extendedBolusAmount = 0.0
            ap550Pump.extendedBolusStart = 0
            ap550Pump.isExtendedInProgress = false
        } else {
            aapsLogger.debug(LTag.PUMPBTCOMM, "No change in extended bolus. Current state: ${ap550Pump.isExtendedInProgress}")
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Is extended bolus running: $isExtendedInProgress")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus min: $extendedBolusMinutes")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus amount: $extendedBolusAmount")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus so far in minutes: $extendedBolusSoFarInMinutes")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus absolute rate: $extendedBolusAbsoluteRate")
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus start: " + dateUtil.dateAndTimeString(extendedBolusStart))
        aapsLogger.debug(LTag.PUMPBTCOMM, "Extended bolus remaining minutes: $extendedBolusRemainingMinutes")
    }

    // ExtendedBolus 开始时间
    private fun getDateFromSecAgo(tempBasalAgoSecs: Int): Long {
        return (floor(System.currentTimeMillis() / 1000.0) - tempBasalAgoSecs).toLong() * 1000
    }

    // because there is no fixed timestamp of start allow update of eb only if tbr start differs more
    private fun isWithin3Sec(newStart: Long) = abs(newStart - ap550Pump.extendedBolusStart) < 3000
}