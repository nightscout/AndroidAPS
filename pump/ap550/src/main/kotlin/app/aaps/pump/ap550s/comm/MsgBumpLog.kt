package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventGetOtherLog

class MsgBumpLog(
    deps: Ap550MessageDeps,
    logType: Int
) : MessageBase(deps) {


    init {
        setCommand(0x0A02)
        addParamByte(logType.toByte())
        if (logType == 0) {
            addParamInt32(ap550Pump.otherIndex + 1)
            val index = ap550Pump.otherIndex + 1
            aapsLogger.debug(LTag.PUMPCOMM, "发送获取其他日志的命令,序号为$index")
        } else {
            addParamInt32(ap550Pump.basicIndex + 1)
            val index = ap550Pump.basicIndex + 1
            aapsLogger.debug(LTag.PUMPCOMM, "发送获取基础率日志的命令,序号为$index")
        }
    }

    override fun handleMessage(bytes: ByteArray) {

        aapsLogger.debug(LTag.PUMPCOMM, "收到获取日志命令的回复")
        if(bytes.isNotEmpty()){
            val packageSum = intFromBuffReverse(bytes, 0, 2)
            val packageNum = intFromBuffReverse(bytes, 2, 2)
            val logType = intFromBuff(bytes, 4,1)
            val logTypeString = when(logType){
                0 -> "其他日志"
                1 -> "基础率日志"
                else -> "未知日志"
            }
            if (packageSum <= 0 && logType == 0) {
                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum")
            } else if (packageSum <=0 && logType == 1) {
                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum")
                aapsLogger.debug(LTag.PUMPCOMM, "无基础率日志,准备获取其他日志")
                rxBus.send(EventGetOtherLog(0))
            } else {

                val lastIndex = intFromBuff(bytes, 6,4)

                if (logType == 0) {
                    ap550Pump.otherIndex = lastIndex
                } else {
                    ap550Pump.basicIndex = lastIndex
                }

                // 提取200字节的历史记录数据
                val logData = bytes.copyOfRange(16, 116)
                // 打印历史记录数据(16进制格式)
                val hexString = buildString {
                    for (i in logData.indices) {
                        append(String.format("%02X ", logData[i]))
                        if ((i + 1) % 16 == 0) append("\n") // 每16字节换行
                    }
                }

                try {
                    if (logType == 1) {
                        val logParase = bumpLogParase.getLogString(logData, true)
                        aapsLogger.debug(LTag.PUMPBTCOMM, logParase)
                    } else {
                        val logParase = bumpLogParase.getLogString(logData, false)
                        aapsLogger.debug(LTag.PUMPBTCOMM, logParase)
                    }
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMPCOMM, "日志解析错误: ${e.message}")
                }



                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum, 当前日志索引=$lastIndex, 日志长度=${logData.size}, 日志内容=\n$hexString")

                if (packageSum == packageNum && logType == 1 ) {
                    aapsLogger.debug(LTag.PUMPCOMM, "基础率日志接收完成,准备获取其他日志")
                    rxBus.send(EventGetOtherLog(0))
                }
            }

        }
    }

}