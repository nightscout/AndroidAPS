package app.aaps.pump.ap550s.comm

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550StringNonKey
import app.aaps.pump.ap550s.keys.Ap550LongNonKey
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import app.aaps.core.interfaces.pump.PumpRate
import kotlinx.coroutines.runBlocking
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.ap550s.R
import org.joda.time.DateTime
import kotlin.math.abs
import kotlin.math.min

class MsgTempBasalHistory(
        deps: Ap550MessageDeps,
        time: Long
) : MessageBase(deps) {

    init {
        setCommand(0x3301)
        addParamDateTimeReversed(time)
    }

    override fun handleMessage(bytes: ByteArray) {
        if(intFromBuff(bytes, 0, 1)==0xff && intFromBuff(bytes, 1, 1)==0xff){   // ff ff 表示为返回空
            aapsLogger.debug(LTag.PUMPCOMM, "Remaining insulin response is empty")
            return
        }

        val time = DateTime(
                2000+intFromBuff(bytes, 1, 1),  // year
                intFromBuff(bytes, 2, 1),  // month
                intFromBuff(bytes, 3, 1),  // day
                intFromBuff(bytes, 4, 1),  // hours
                intFromBuff(bytes, 5, 1),  // minutes
                intFromBuff(bytes, 6, 1),  // seconds
        ).millis
        var value = intFromBuff(bytes, 7, 2)/1000.0

        // (1) DCN18及以上临时基础率持续时间为秒
        // (2) DCN18以下临时基础率持续时间为分钟
        // 持续时间的究极单位是毫秒
        var tempBasalDuration = intFromBuff(bytes, 9, 2).toLong()
        tempBasalDuration = if (ap550Pump.pumpVersionString != rh.gs(R.string.ap550_version_before_DCN18)) {
            T.secs(tempBasalDuration * 2).msecs()
        } else {
            T.mins(tempBasalDuration).msecs()
        }
        val isAbsolute =  intFromBuff(bytes, 11, 1)>1

        if (!isAbsolute) {
            value *= 100
        }

//        val profile = runBlocking { profileFunction.getProfile() } ?: return
//        if(!isAbsolute){
//            val percent =constraintChecker.applyBasalPercentConstraints(    // 限制百分比
//                ConstraintObject<Int>(
//                    (value*100).toInt(),
//                    aapsLogger
//                ), profile
//            ).value()
//            if(abs(percent - value * 100) <10){    // 泵和AAPS步进不一致
//                value *= 100
//            }else{
//                value = percent.toDouble()
//            }
//        } else {
//            value = constraintChecker.applyBasalConstraints(    // 对绝对基础率进行限制
//                ConstraintObject<Double>(value, aapsLogger),
//                profile
//            ).value()
//        }

        if (preferences.get(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect) && ap550Pump.pumpVersionString != rh.gs(R.string.ap550_version_before_DCN18)) {
            val timestamp = preferences.get(Ap550LongNonKey.TempBasalRunningTimestamp) // 断连时还在运行的临时基础率的开始时间
            val disconnectTimestamp = preferences.get(Ap550LongNonKey.TempBasalRunningDisconnectTimestamp) // 断连时间戳
            val duration = preferences.get(Ap550LongNonKey.TempBasalRunningDuration)
            val serialNumber = preferences.get(Ap550StringNonKey.TempBasalRunningSerialNumber)
            aapsLogger.debug(LTag.PUMPCOMM, "time basal running after disconnect time: $time,  timestamp: $timestamp, disconnectTimestamp: $disconnectTimestamp, duration: $duration, serialNumber: $serialNumber")

            if (timestamp > 0 && disconnectTimestamp > 0 && duration > 0 && serialNumber != "") {

                if (abs(timestamp - time) > 13 * 1000 || serialNumber != ap550Pump.serialNumber) { //时间差大于13秒钟(AAPS和泵的时间差最多10秒+通讯的时间差3秒），说明泵上没有对应的这条临时基础率记录，直接停止这条临时基础率，停止时间戳为断连的时间戳
                    aapsLogger.debug(LTag.PUMPCOMM, "时间差大于3秒或泵的序列号不一致，temp basal disconnect: $timestamp, record from bump:$time")
                    preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, false)
                    val endTimestamp = min(disconnectTimestamp, timestamp + duration)
                    aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory stop time: $endTimestamp, serialNumber: $serialNumber")
runBlocking {
                    val s = pumpSync.syncStopTemporaryBasalWithPumpId(
                        endTimestamp,
                        endTimestamp,
                        PumpType.AP550S,
                        serialNumber
                    )
                    aapsLogger.debug(LTag.PUMPCOMM, "temp basal after disconnect stop success: $s")
                }
                } else {
                    val success = runBlocking { pumpSync.syncTemporaryBasalWithPumpId(
                        timestamp,
                        PumpRate(value),
                        tempBasalDuration + 1,
                        isAbsolute,
                        PumpSync.TemporaryBasalType.NORMAL,
                        timestamp,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    ) }
                    aapsLogger.debug(LTag.PUMPCOMM, "temp basal after disconnect success: $success")
                    preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, false)
                    return
                }
            } else {
                preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, false)
            }
        }

        if(tempBasalDuration>1){
            aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory time: $time, tempBasalDuration:$tempBasalDuration, ${time+tempBasalDuration}")
            //取出数据库中最近一条记录，如果起始时间和泵上记录的起始时间相差小于3秒，就认为是同一条记录，用AAPS记录的起始时间作为这条记录的起始时间，避免插入新的记录
            val lastestTempBasalTime = runBlocking { persistenceLayer.getLastTemporaryBasalRecord() }?.timestamp

            // 避免以下场景出现问题：下发临时基础率时也下发了查询泵状态的指令（下发了查询临时基础率记录的指令），先插入了新的临时基础率记录，然后才返回查询临时基础率记录的回复（回复的是旧的记录），这个旧的记录会打乱AAPS上的旧记录和新记录
            if (lastestTempBasalTime != null && (lastestTempBasalTime - time) > 13 * 1000) return


            val timeAfterProcess = if (lastestTempBasalTime != null) {
                aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory lastestTempBasalTime: $lastestTempBasalTime")
                if (abs(lastestTempBasalTime - time) > 13 * 1000) { //todo:还需要判断泵序列号是都一样
                    time
                } else {
                    lastestTempBasalTime
                }
            } else {
                time
            }

//            val timeAfterProcess = if (lastestTempBasalTime != null) {
//                aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory lastestTempBasalTime: $lastestTempBasalTime")
//                if (abs(lastestTempBasalTime - time) > 60 * 1000) { //todo:还需要判断泵序列号是都一样
//                    time
//                } else {
//                    lastestTempBasalTime
//                }
//            } else {
//                time
//            }

            aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory timeAfterProcess: $timeAfterProcess")
            val success = runBlocking {
                pumpSync.syncTemporaryBasalWithPumpId(
                    timeAfterProcess,
                    PumpRate(value),
                    tempBasalDuration + 1,
                    isAbsolute,
                    PumpSync.TemporaryBasalType.NORMAL,
                    timeAfterProcess,
                    PumpType.AP550S,
                    ap550Pump.serialNumber
                )
            }
            aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory success: $success")
            if (success) {
                runBlocking {
                    val s = pumpSync.syncStopTemporaryBasalWithPumpId(
                        timeAfterProcess + tempBasalDuration,
                        timeAfterProcess + tempBasalDuration,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    )
                    aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory stop success: $s")
                }
            }
        }
        aapsLogger.debug(LTag.PUMPCOMM, "temp basal insulin time: ${dateUtil.dateAndTimeString(time)}, value: $value")
    }
}