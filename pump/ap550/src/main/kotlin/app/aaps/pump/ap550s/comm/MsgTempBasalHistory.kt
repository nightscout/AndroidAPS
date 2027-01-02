package app.aaps.pump.ap550s.comm

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550StringNonKey
import app.aaps.pump.ap550s.keys.Ap550LongNonKey
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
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
        // Parse the frame synchronously; it is not touched after handleMessage returns.
        // dateTimeSecFromBuff 含 DST gap 处理
        val time = dateTimeSecFromBuff(bytes, 1)
        var value = intFromBuff(bytes, 7, 2)/1000.0

        // DCN18及以上临时基础率持续时间为秒，换算成毫秒
        var tempBasalDuration = intFromBuff(bytes, 9, 2).toLong()
        tempBasalDuration = T.secs(tempBasalDuration * 2).msecs()
        val isAbsolute =  intFromBuff(bytes, 11, 1)>1

        if (!isAbsolute) {
            value *= 100
        }

        // Persistence work runs off the BLE callback thread, serialized in frame arrival order.
        launchSync {
            if (preferences.get(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect)) {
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
                        val s = pumpSync.syncStopTemporaryBasalWithPumpId(
                            endTimestamp,
                            endTimestamp,
                            PumpType.AP550S,
                            serialNumber
                        )
                        aapsLogger.debug(LTag.PUMPCOMM, "temp basal after disconnect stop success: $s")
                    } else {
                        val success = pumpSync.syncTemporaryBasalWithPumpId(
                            timestamp,
                            PumpRate(value),
                            tempBasalDuration + 1,
                            isAbsolute,
                            PumpSync.TemporaryBasalType.NORMAL,
                            timestamp,
                            PumpType.AP550S,
                            ap550Pump.serialNumber
                        )
                        aapsLogger.debug(LTag.PUMPCOMM, "temp basal after disconnect success: $success")
                        preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, false)
                        return@launchSync
                    }
                } else {
                    preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, false)
                }
            }

            if(tempBasalDuration>1){
                aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory time: $time, tempBasalDuration:$tempBasalDuration, ${time+tempBasalDuration}")
                // 只在本泵当前序列号的有效记录中查找最近一条临时基础率，避免拿其他泵的记录做时间对齐
                val lastestTempBasalTime = persistenceLayer
                    .getTemporaryBasalsStartingFromTime(time - 13 * 1000, true)
                    .lastOrNull {
                        it.ids.pumpType == PumpType.AP550S &&
                            it.ids.pumpSerial == ap550Pump.serialNumber &&
                            it.isAbsolute == isAbsolute
                    }?.timestamp

                // 避免以下场景出现问题：下发临时基础率时也下发了查询泵状态的指令（下发了查询临时基础率记录的指令），先插入了新的临时基础率记录，然后才返回查询临时基础率记录的回复（回复的是旧的记录），这个旧的记录会打乱AAPS上的旧记录和新记录
                if (lastestTempBasalTime != null && (lastestTempBasalTime - time) > 13 * 1000) return@launchSync

                val timeAfterProcess = if (lastestTempBasalTime != null) {
                    aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory lastestTempBasalTime: $lastestTempBasalTime")
                    if (abs(lastestTempBasalTime - time) > 13 * 1000) {
                        time
                    } else {
                        lastestTempBasalTime
                    }
                } else {
                    time
                }

                aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory timeAfterProcess: $timeAfterProcess")
                val success = pumpSync.syncTemporaryBasalWithPumpId(
                    timeAfterProcess,
                    PumpRate(value),
                    tempBasalDuration + 1,
                    isAbsolute,
                    PumpSync.TemporaryBasalType.NORMAL,
                    timeAfterProcess,
                    PumpType.AP550S,
                    ap550Pump.serialNumber
                )
                aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory success: $success")
                if (success) {
                    val s = pumpSync.syncStopTemporaryBasalWithPumpId(
                        timeAfterProcess + tempBasalDuration,
                        timeAfterProcess + tempBasalDuration,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    )
                    aapsLogger.debug(LTag.PUMPCOMM, "MsgTempBasalHistory stop success: $s")
                }
            }
            aapsLogger.debug(LTag.PUMPCOMM, "temp basal insulin time: ${dateUtil.dateAndTimeString(time)}, value: $value")
        }
    }
}
