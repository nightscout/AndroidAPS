package app.aaps.pump.ap550s.comm

import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanKey
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.pump.ap550s.R
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.objects.constraints.ConstraintObject
import kotlin.math.abs
import kotlin.math.floor

class MsgStatusTempBasal(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0205)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    var isTempBasalInProgress = false
    var tempBasalPercent = 0
    var isAPSTempBasalInProgress = false
    var tempBasalTotalMin = 0
    var tempBasalRunningSeconds = 0
    var isManual = 0
    var maxPercent = 300

    override fun handleMessage(bytes: ByteArray) {
        isTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x01 == 0x01

        if(ap550Pump.pumpVersionCode1==0||ap550Pump.pumpVersionCode1==21){  // DCN15 版本
            isAPSTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x02 == 0x02
            tempBasalPercent = intFromBuff(bytes, 1, 1)
            tempBasalTotalMin = intFromBuff(bytes, 2, 1) * 30
            tempBasalRunningSeconds = intFromBuff(bytes, 3, 3)
            isManual = intFromBuff(bytes, 6, 1)
            maxPercent = 200
        }else if(ap550Pump.pumpVersionCode1>=22) {                           // DCN16 版本
            isAPSTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x02 == 0x02
            tempBasalPercent = intFromBuff(bytes, 1, 2)
            tempBasalTotalMin = intFromBuff(bytes, 3, 1) * 30
            tempBasalRunningSeconds = intFromBuff(bytes, 4, 3)
            isManual = intFromBuff(bytes, 7, 1)
            maxPercent = 300
        }

        // 表明此时是百分比模式临时基础率
        ap550PumpPlugin.pumpDescription.tempBasalStyle = PumpDescription.PERCENT

        if (tempBasalPercent > maxPercent) {
            aapsLogger.debug(LTag.PUMPCOMM, "Temp basal percent limit: $tempBasalPercent")
            tempBasalPercent = maxPercent
        }
        tempBasalTotalMin = if (tempBasalTotalMin == 150) 15 else if (tempBasalTotalMin == 160) 30 else tempBasalTotalMin
        val tempBasalTotalSec = tempBasalTotalMin * 60
        val tempBasalRemainingMin = (tempBasalTotalSec - tempBasalRunningSeconds) / 60
        val tempBasalStart = if (isTempBasalInProgress) getDateFromSecAgo(tempBasalRunningSeconds) else 0
        if (isTempBasalInProgress && !isWithin3Sec(tempBasalStart)) {
            aapsLogger.debug(LTag.PUMPCOMM, "上一个tempBasalStart = ${ap550Pump.tempBasalStart}")
            ap550Pump.tempBasalStart = tempBasalStart
            ap550Pump.tempBasalPercent = tempBasalPercent
            ap550Pump.tempBasalDuration = T.mins(tempBasalTotalMin.toLong()).msecs()
            aapsLogger.debug(LTag.PUMPCOMM, "New temp basal detected")
        } else if (!isTempBasalInProgress) {
            aapsLogger.debug(LTag.PUMPCOMM, "Temp basal stopped. Previous state: ${ap550Pump.isTempBasalInProgress}")
            ap550Pump.isTempBasalInProgress = false
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "No change in temp basal. Current state: ${ap550Pump.isTempBasalInProgress}")
        }

        aapsLogger.debug(LTag.PUMPCOMM, "临时基础率状态-ap550Pump.tempBasalPercent = ${ap550Pump.tempBasalPercent}")
        val profile = runBlocking { profileFunction.getProfile() } ?: return
        var percent = constraintChecker.applyBasalPercentConstraints(    // 限制临时基础率
            ConstraintObject<Int>(
                ap550Pump.tempBasalPercent,
                aapsLogger
            ), profile
        ).value()

        // 约束应用完成以后恢复到原本设置的模式
        val sp550BasalIsPercent = preferences.get(Ap550BooleanKey.BasalIsPercent)
        ap550PumpPlugin.pumpDescription.tempBasalStyle = if (sp550BasalIsPercent) PumpDescription.PERCENT else PumpDescription.ABSOLUTE

        aapsLogger.debug(LTag.PUMPCOMM, "临时基础率状态-percentAfterConstraintChecker = $percent")
        if(abs(percent-ap550Pump.tempBasalPercent)<10){     // AAPS上的临时基础率的刻度为10，泵上为5
            percent = ap550Pump.tempBasalPercent
        }
        ap550Pump.tempBasalPercent = percent  // 限制临时基础率，防止在其它地方出现问题
        aapsLogger.debug(LTag.PUMPCOMM, "临时基础率状态-ap550Pump.tempBasalPercent = ${ap550Pump.tempBasalPercent}")

        if (isManual == 1) {    // 泵主动打临时基础率
            ap550Pump.isManual = 1
            // Fire-and-forget: handleMessage runs on the BLE callback thread, blocking here
            // would deadlock the whole GATT client (the reply queues behind this handler).
            scope.launch {
                commandQueue.tempBasalPercent(percent, tempBasalTotalMin, true, profile, PumpSync.TemporaryBasalType.NORMAL)
            }
        }else{                  // AAPS拉取泵上临时基础率
            ap550Pump.isManual = 0
            if (ap550Pump.isTempBasalInProgress) {    // 重连后，泵上临时基础率能够同步给AAPS
runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                                        ap550Pump.tempBasalStart,
                                        PumpRate(percent.toDouble()),
                                        ap550Pump.tempBasalDuration,
                                        false,
                                        PumpSync.TemporaryBasalType.NORMAL,
                                        ap550Pump.tempBasalStart,
                                        PumpType.AP550S,
                                        ap550Pump.serialNumber
                                    )
                }
            }
        }

        aapsLogger.debug(LTag.PUMPCOMM, "Is temp basal running: $isTempBasalInProgress")
        aapsLogger.debug(LTag.PUMPCOMM, "Is APS temp basal running: $isAPSTempBasalInProgress")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal percent: $tempBasalPercent")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal remaining min: $tempBasalRemainingMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal total min: $tempBasalTotalMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal start: " + dateUtil.dateAndTimeString(tempBasalStart))
    }

    private fun getDateFromSecAgo(tempBasalAgoSecs: Int): Long {
        return (floor(dateUtil.now() / 1000.0) - tempBasalAgoSecs).toLong() * 1000
    }

    // because there is no fixed timestamp of start allow update of tbr only if tbr start differs more
//    private fun isWithin3Sec(newStart: Long) = abs(newStart - ap550Pump.tempBasalStart) < 3000

    private fun isWithin3Sec(newStart: Long): Boolean {
        if (ap550Pump.tempBasalStart <= 0){
            val lastestTempBasalTime = runBlocking { persistenceLayer.getLastTemporaryBasalRecord() }?.timestamp
            if (lastestTempBasalTime != null){
                ap550Pump.tempBasalStart = lastestTempBasalTime
                ap550Pump.tempBasalPercent = tempBasalPercent
                ap550Pump.tempBasalDuration = T.mins(tempBasalTotalMin.toLong()).msecs()
                return abs(newStart - lastestTempBasalTime) < 3000
            } else {
                return false
            }
        } else {
            return abs(newStart - ap550Pump.tempBasalStart) < 3000
        }
    }

}