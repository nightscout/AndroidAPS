package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventAp550SyncStatus
import app.aaps.pump.ap550s.database.Ap550HistoryRecord


open class MsgHistoryAll(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x41F2)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "Ap550History Message received: ${toHexString(bytes)}")
        val recordCode = intFromBuff(bytes, 0, 1).toByte()
        val date = dateFromBuff(bytes, 1) // 3 bytes
        val dailyBasal = intFromBuff(bytes, 4, 2) * 0.01
        val dailyBolus = intFromBuff(bytes, 6, 2) * 0.01
        //val paramByte5 = intFromBuff(bytes, 4, 1).toByte()
        //val paramByte6 = intFromBuff(bytes, 5, 1).toByte()
        val paramByte7 = intFromBuff(bytes, 6, 1).toByte()
        val paramByte8 = intFromBuff(bytes, 7, 1).toByte()
        val value = intFromBuff(bytes, 8, 2).toDouble()
        val duration = intFromBuff(bytes, 10, 2).toLong()
        val apHistoryRecord = Ap550HistoryRecord(
            timestamp = date,
            code = recordCode
        )
        apHistoryRecord.code = recordCode
        // apHistoryRecord.setBytes(bytes)
        var messageType = ""
        when (recordCode) {
            RecordTypes.RECORD_TYPE_BOLUS -> {
                val datetime = dateTimeFromBuffBolus(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetime
                /*when (0xF0 and paramByte8.toInt()) {
                    0xA0 -> {
                        apHistoryRecord.bolusType = "Normal"
                        messageType += "N bolus"
                    }

                    0xC0 -> {
                        apHistoryRecord.bolusType = "Square"
                        messageType += "S bolus"
                    }

                    0x80 -> {
                        apHistoryRecord.bolusType = "Double"
                        messageType += "D bolus"
                    }

                    else -> apHistoryRecord.bolusType = "None"
                }*/

                when (0xF0 and paramByte8.toInt()) {
                    0xA0 -> {
                        apHistoryRecord.bolusType = "常规大剂量"
                        messageType += "常规大剂量"
                    }

                    0xC0 -> {
                        apHistoryRecord.bolusType = "方波大剂量"
                        messageType += "方波大剂量"
                    }

                    0x80 -> {
                        apHistoryRecord.bolusType = "双波大剂量"
                        messageType += "双波大剂量"
                    }

                    else -> apHistoryRecord.bolusType = "无"
                }

                apHistoryRecord.duration = ((paramByte8.toInt() and 0x0F) * 60 + paramByte7.toInt()).toLong()
                apHistoryRecord.value = value * 0.001
            }

            RecordTypes.RECORD_TYPE_DAILY     -> {
                // messageType += "dailyinsulin"
                messageType += "日总量"
                apHistoryRecord.timestamp = date
                apHistoryRecord.dailyBasal = dailyBasal
                apHistoryRecord.dailyBolus = dailyBolus
            }

            RecordTypes.RECORD_TYPE_PRIME     -> {
                messageType += "prime"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value * 0.01
            }

            RecordTypes.RECORD_TYPE_ERROR     -> {
                messageType += "错误"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value * 0.01
            }

            RecordTypes.RECORD_TYPE_REFILL    -> {
                // messageType += "refill"
                messageType += "充盈"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value
                var stringRecordValue = "None"
                when (value) {
                    /*7.0 -> stringRecordValue = "Quantitative Filling"
                    8.0 -> stringRecordValue = "Reset Filling"*/

                    7.0 -> stringRecordValue = "定量充盈"
                    8.0 -> stringRecordValue = "复位充盈"
                }
                apHistoryRecord.stringValue = stringRecordValue
            }

            RecordTypes.RECORD_TYPE_BASALHOUR -> {
                // messageType += "temp basals"
                messageType += "临时基础率"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.stringValue = paramByte8.toString()
                
                if (apHistoryRecord.stringValue == "1") //按百分比注射
                {
                    apHistoryRecord.value = value
                }
                else if (apHistoryRecord.stringValue == "2")//按照速率注射
                {
                    apHistoryRecord.value = value * 0.001
                }
                apHistoryRecord.duration = duration
            }

            RecordTypes.RECORD_TYPE_TB        -> {
                // messageType += "tb"
                messageType += "临时基础率"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value * 0.01
            }

            RecordTypes.RECORD_TYPE_GLUCOSE   -> {
                // messageType += "glucose"
                messageType += "血糖"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value
            }

            RecordTypes.RECORD_TYPE_CARBO     -> {
                // messageType += "carbo"
                messageType += "碳水"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                apHistoryRecord.value = value
            }

            RecordTypes.RECORD_TYPE_ALARM     -> {
                // messageType += "alarm"
                messageType += "报警"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                var strAlarm = "None"
                when (paramByte8.toInt()) {
                    /*1 -> strAlarm = "Battery Exhaust"
                    2 -> strAlarm = "Motor Error"
                    3 -> strAlarm = "Dosage Exhaust"
                    4 -> strAlarm = "Pipe Block"
                    5 -> strAlarm = "No Reservoir"
                    6 -> strAlarm = "Pipe Off"
                    7 -> strAlarm = "Battery Low"
                    8 -> strAlarm = "Dosage Low"*/

                    1 -> strAlarm = "电量耗尽"
                    2 -> strAlarm = "机械故障"
                    3 -> strAlarm = "药量耗尽"
                    4 -> strAlarm = "管路堵塞"
                    5 -> strAlarm = "储液器空"
                    6 -> strAlarm = "管路脱落"
                    7 -> strAlarm = "电量低"
                    8 -> strAlarm = "药量低"
                }
                apHistoryRecord.alarm = strAlarm
                apHistoryRecord.value = value * 0.01
            }

            RecordTypes.RECORD_TYPE_SUSPEND   -> {
                // messageType += "suspend"
                messageType += "暂停"
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                var strRecordValue = "Off"
                if (paramByte8.toInt() == 79) strRecordValue = "On"
                apHistoryRecord.stringValue = strRecordValue
            }

            RecordTypes.RECORD_TYPE_PARAMMODIFY -> {
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                var paramType = ""
                when (paramByte8.toInt()) {
                    1 -> paramType = "基础率模式"
                    6 -> paramType = "低药量报警阈值"
                    7 -> paramType = "大剂量最大值"
                    8 -> paramType = "基础率最大值"
                    10 -> paramType = "报警方式"
                    9 -> paramType = "快捷大剂量开关"
                    25 -> paramType = "泵上暂停/恢复注射"
                    17 -> paramType = "泵上控制泵暂停/恢复注射"
                    19 -> paramType = "泵上修改时间"
                    27 -> paramType = "AAPS上修改泵时间"
                    28 -> paramType = "AAPS控制泵暂停/恢复注射"
                    26 -> paramType = "设备开机"
                    29 -> paramType = "首次开机修改时间"
                    30 -> paramType = "关机时间超过24小时后重新设置时间"
                    31 -> paramType = "RTC异常重新设置时间"
                    32 -> paramType = "AAPS将泵设置为静音"
                }
                apHistoryRecord.stringValue = paramType
                val paramByte11 = intFromBuff(bytes, 10, 4).toByte()
//                apHistoryRecord.alarm = paramByte11.toString()
                apHistoryRecord.alarm = "N.A"
                if (paramByte8.toInt() == 25 || paramByte8.toInt() == 28 || paramByte8.toInt() == 17) {
                    val stopResumeType = intFromBuff(bytes, 8, 1)
                    aapsLogger.debug(LTag.PUMPCOMM, "StopResumeType: $stopResumeType")
                    if (stopResumeType == 1) {
                        apHistoryRecord.alarm = "恢复注射"
                    } else {
                        apHistoryRecord.alarm = "暂停注射"
                    }
                }
            }

            RecordTypes.RECORD_TYPE_BASALMODIFY -> {
                val datetimewihtsec = dateTimeSecFromBuff(bytes, 1) // 6 bytes
                apHistoryRecord.timestamp = datetimewihtsec
                val basisType = intFromBuff(bytes, 10, 1)
                // 解析48个半小时的基础率值
                val basalRates = DoubleArray(48)
                for (i in 0 until 48) {
                    basalRates[i] = (intFromBuffReverse(bytes, 16 + i * 2, 2).toDouble() / 1000)
                }
                // 合并连续相同的基础率值
                val mergedBasalString = mergeBasalRates(basalRates)
                apHistoryRecord.value = basisType.toDouble()
                apHistoryRecord.stringValue = mergedBasalString
            }

            17.toByte()  -> failed = true
        }
        // databaseHelper.createOrUpdate(apHistoryRecord)
        aapsLogger.debug(LTag.PUMPCOMM, "Ap550HistoryRecord: $apHistoryRecord, MessageType = $messageType")
        // Room insert runs off the BLE callback thread, serialized in frame arrival order.
        val syncStatus = dateUtil.dateAndTimeString(apHistoryRecord.timestamp) + " " + messageType
        launchSync {
            ap550HistoryRecord.createOrUpdate(apHistoryRecord)
            rxBus.send(EventAp550SyncStatus(syncStatus))
        }
    }

    private fun mergeBasalRates(rates: DoubleArray): String {
        if (rates.isEmpty()) return ""

        val result = StringBuilder()
        var startIndex = 0
        var currentRate = rates[0]

        for (i in 1 until rates.size) {
            if (rates[i] != currentRate) {
                // 当前段结束，添加到结果中
                if (result.isNotEmpty()) result.append("\n")
                result.append(formatTimeRange(startIndex, i - 1)).append(" ").append(String.format("%.2f", currentRate)).append("U/h")

                // 开始新段
                startIndex = i
                currentRate = rates[i]
            }
        }

        // 添加最后一段
        if (result.isNotEmpty()) result.append("\n")
        result.append(formatTimeRange(startIndex, rates.size - 1)).append(" ").append(String.format("%.2f", currentRate)).append("U/h")

        return result.toString()
    }

    private fun formatTimeRange(startIndex: Int, endIndex: Int): String {
        val startHour = startIndex / 2
        val startMinute = if (startIndex % 2 == 0) "00" else "30"

        val endHour = (endIndex + 1) / 2
        val endMinute = if ((endIndex + 1) % 2 == 0) "00" else "30"

        val startFormatted = String.format("%02d:%s", startHour, startMinute)
        val endFormatted = if (endHour >= 24) "24:00" else String.format("%02d:%s", endHour, endMinute)

        return "$startFormatted-$endFormatted"
    }


}