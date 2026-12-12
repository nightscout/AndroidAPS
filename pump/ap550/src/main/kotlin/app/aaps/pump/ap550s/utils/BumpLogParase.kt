package app.aaps.pump.ap550s.utils


class BumpLogParase {

    fun formatRecTime(data: ByteArray): String {
        return String.format("%02d", data[0]) + "-" +
                String.format("%02d", data[1]) + "-" +
                String.format("%02d", data[2]) + "-" +
                String.format("%02d", data[3]) + "-" +
                String.format("%02d", data[4]) + "-" +
                String.format("%02d", data[5])
    }

    fun formatHostId(data: ByteArray): String {
        return String.format("%02X", data[6]) +
                String.format("%02X", data[7]) +
                String.format("%02X", data[8]) +
                String.format("%02X", data[9]) +
                String.format("%02X", data[10]) +
                String.format("%02X", data[11]) +
                String.format("%02X", data[12]) +
                String.format("%02X", data[13]) +
                String.format("%02X", data[14]) +
                String.format("%02X", data[15])
    }

    fun getCommandString(data: ByteArray): String {
        val byte5 = data[20].toInt() and 0xFF
        val byte6 = data[21].toInt() and 0xFF
        return when {
            byte5 == 0x01 && byte6 == 0x01 -> "常规大剂量停止"
            byte5 == 0x01 && byte6 == 0x02 -> "常规大剂量开始"
            byte5 == 0x04 && byte6 == 0x07 -> "扩展大剂量开始"
            byte5 == 0x04 && byte6 == 0x06 -> "扩展大剂量停止"
            byte5 == 0x33 && byte6 == 0x02 -> "基础率修改"
            byte5 == 0x04 && byte6 == 0x01 -> "百分比类型临时基础率开始"
            byte5 == 0x04 && byte6 == 0x03 -> "临时基础率停止"
            byte5 == 0x02 && byte6 == 0x0e -> "速率类型临时基础率开始"
            byte5 == 0x33 && byte6 == 0x0a -> "设置泵时间"
            byte5 == 0x0a && byte6 == 0x04 -> "暂停/恢复注射"
            else -> "Unknown"

        }
    }

    fun getBasalRateString(data: ByteArray): String {
        val basalRates = DoubleArray(24)
        for (i in 0 until 24) {
            basalRates[i] = (intFromBuff(data, 22 + i * 2, 2).toDouble() / 100)
        }
        // 合并连续相同的基础率值
        val mergedBasalString = mergeBasalRates(basalRates)
        return mergedBasalString
    }

    fun intFromBuff(buff: ByteArray, buffOffset: Int, length: Int): Int {
        val offset = buffOffset
        when (length) {
            1 -> return byteFromRawBuff(buff, offset)
            2 -> return (byteFromRawBuff(buff, offset) shl 8) + byteFromRawBuff(buff, offset + 1)
            3 -> return (byteFromRawBuff(buff, offset + 2) shl 16) + (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset)
            4 -> return (byteFromRawBuff(buff, offset + 3) shl 24) + (byteFromRawBuff(buff, offset + 2) shl 16) + (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset)
        }
        return 0
    }

    private fun byteFromRawBuff(buff: ByteArray, offset: Int): Int {
        return buff[offset].toInt() and 0xFF
    }


    fun mergeBasalRates(rates: DoubleArray): String {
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


    fun formatTimeRange(startIndex: Int, endIndex: Int): String {
        val startHour = startIndex
        val startMinute = "00"

        val endHour = endIndex + 1
        val endMinute = "00"

        val startFormatted = String.format("%02d:%s", startHour, startMinute)
        val endFormatted = if (endHour >= 24) "24:00" else String.format("%02d:%s", endHour, endMinute)

        return "$startFormatted-$endFormatted"
    }

    //将16字节的指令显示在字符串中
    fun formatCommand(data: ByteArray): String {
        val result = StringBuilder()
        for (i in 16 until data.size) {
            result.append(String.format("%02X", data[i])).append(" ")
        }
        return result.toString().trim()
    }



    fun getLogString(data: ByteArray, isBasalLog: Boolean): String {
        var logString = ""
        val recordCount = 40 //基础率日志每条记录76个字节，其他类型的日志每条记录38个字节
        if (isBasalLog) {
            val timeString = formatRecTime(data)
            val hostIdString = formatHostId(data)
            val commandString = getCommandString(data)
            val basalString = getBasalRateString(data)
            val rawCommandString = formatCommand(data)
            logString =
                "$timeString $hostIdString $commandString\n 原始命令为 $rawCommandString\n  基础率为 $basalString"
        } else {
            for (i in 0 until data.size / recordCount) {
                //如果全为0x00，则跳过
                if (data.sliceArray(i * recordCount until (i + 1) * recordCount).all { it == 0.toByte() }) continue
                val timeString = formatRecTime(data.sliceArray(i * recordCount until (i + 1) * recordCount))
                val hostIdString = formatHostId(data.sliceArray(i * recordCount until (i + 1) * recordCount))
                val commandString = getCommandString(data.sliceArray(i * recordCount until (i + 1) * recordCount))
                val rawCommandString = formatCommand(data.sliceArray(i * recordCount until (i + 1) * recordCount))
                logString =
                    "$logString\n $timeString $hostIdString $commandString\n 原始命令为 $rawCommandString"
            }
        }
        return logString
    }
}