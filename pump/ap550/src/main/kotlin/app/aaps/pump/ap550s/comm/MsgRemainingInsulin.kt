package app.aaps.pump.ap550s.comm

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import kotlinx.coroutines.runBlocking
import org.joda.time.DateTime

class MsgRemainingInsulin(
    deps: Ap550MessageDeps,
    time: Long
) : MessageBase(deps) {

    init {
        setCommand(0x3106)
        addParamDateTimeReversed(time)
    }

    override fun handleMessage(bytes: ByteArray) {
        if (intFromBuff(bytes, 0, 1)==0xff && intFromBuff(bytes, 1, 1)==0xff){   // ff ff 表示为返回空
            aapsLogger.debug(LTag.PUMPBTCOMM, "Remaining insulin response is empty")
            return
        }

        val code = intFromBuff(bytes, 0, 1) // code
            var sources = "PUMP"           // 来源初始化为AAPS
            var bolusTypeText = ""         // 大剂量类型

            aapsLogger.debug(LTag.PUMPBTCOMM, "Remaining insulin response: code = $code" )
            when(code) {
                0 -> {  sources = "PUMP" ; bolusTypeText = "NORMAL"}
                1 -> {  sources = "PUMP" ; bolusTypeText = "SQUARE"}
                2 -> {  sources = "PUMP" ; bolusTypeText = "DOUBLE"}

                16 -> {  sources = "AAPS" ; bolusTypeText = "NORMAL" }
                17 -> {  sources = "AAPS" ; bolusTypeText = "SMB" }
                18 -> {  sources = "AAPS" ; bolusTypeText = "PRIMING" }
                19 -> {  sources = "AAPS" ; bolusTypeText = "SQUARE"}

                else -> {
                    // 未知记录类型不能默认按扩展大剂量存库，直接忽略
                    aapsLogger.warn(LTag.PUMPBTCOMM, "Remaining insulin response: unknown code $code, skipping record")
                    return
                }
            }

            val time = DateTime(
                2000+intFromBuff(bytes, 1, 1),  // year
                intFromBuff(bytes, 2, 1),  // month
                intFromBuff(bytes, 3, 1),  // day
                intFromBuff(bytes, 4, 1),  // hours
                intFromBuff(bytes, 5, 1),  // minutes
                intFromBuff(bytes, 6, 1),  // seconds
            ).millis

            val value = intFromBuff(bytes, 10, 2)/1000.0

            val timeHour = intFromBuff(bytes, 9, 1) and 0X0F  // 表示小时
            val timeMinute = intFromBuff(bytes, 8, 1) // 表示分钟

            aapsLogger.debug(LTag.PUMPBTCOMM, "Remaining insulin: " +
                    "bolusTypeText = ${bolusTypeText}, " +
                    "timeHour = $timeHour, " +
                    "timeMinute = $timeMinute, " +
                    "time = $time, " +
                    "time = ${dateUtil.dateAndTimeAndSecondsString(time)}")

            when (bolusTypeText) {
                //属于Bolus的范畴
                "NORMAL", "SMB", "PRIMING" -> {
                    val bolusType = BS.Type.fromString(bolusTypeText)
runBlocking {
                        pumpSync.syncBolusWithPumpId(
                                                timestamp = time,
                                                amount = PumpInsulin(value),
                                                type = bolusType,      // 区分是常规大剂量还是SMB
                                                pumpId = time,          // 以泵历史记录时间戳作为pumpID
                                                pumpType = PumpType.AP550S,
                                                pumpSerial = ap550Pump.serialNumber,
                                            )
                    }

                    aapsLogger.debug(LTag.PUMPBTCOMM, "Remaining insulin(Bolus): " +
                            "timeRaw = $time, " +
                            "time = ${dateUtil.dateAndTimeAndSecondsString(time)}, " +
                            "amount = $value, " +
                            "bolusType = $bolusType, " +
                            "bolusSource = $sources")
                }
                // 属于ExtendedBolus的范畴：方波和双波。
                // 泵上报的 value 是总输注量，双波未区分常规量/方波量，只能按扩展大剂量记录。
                // 注意 syncExtendedBolusWithPumpId 的 rate 参数实际是扩展大剂量总量（单位 U），不是每小时速率。
                "SQUARE", "DOUBLE" -> {
                    val durationMilli = T.hours(timeHour.toLong()).msecs() + T.mins(timeMinute.toLong()).msecs()
                    val extendedBolusInfo = "${sources}_$bolusTypeText"
runBlocking {
                        pumpSync.syncExtendedBolusWithPumpId(
                                                timestamp = time - durationMilli,
                                                rate = PumpRate(value),
                                                duration = durationMilli + 1,   // 持续时间加1ms, EB数据结构要求duration > 0
                                                isEmulatingTB = preferences.get(Ap550BooleanNonKey.UseExtended),
                                                pumpId = time - durationMilli,
                                                pumpType = PumpType.AP550S,
                                                pumpSerial = ap550Pump.serialNumber
                                            )
                    }

                    aapsLogger.debug(LTag.PUMPBTCOMM, "Remaining insulin(ExtendedBolus): " +
                            "timeRaw = $time, " +
                            "time = ${dateUtil.dateAndTimeAndSecondsString(time)}, " +
                            "amount = $value, " +
                            "extendedBolusInfo = $extendedBolusInfo")
                }
                else -> {
                    aapsLogger.warn(LTag.PUMPBTCOMM, "Remaining insulin response: unexpected bolus type $bolusTypeText, skipping record")
                }
            }
    }
}