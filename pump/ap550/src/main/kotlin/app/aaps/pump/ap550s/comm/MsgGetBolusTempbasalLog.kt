package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventGetOtherLog


class MsgGetBolusTempbasalLog( //这个指令目前没有使用
    deps: Ap550MessageDeps,
    logType: Int
) : MessageBase(deps) {


    init {
        setCommand(0x0A05)
        addParamByte(logType.toByte()) //1:大剂量记录 2：基础率记录
        if (logType == 1) {
            addParamInt32(ap550Pump.bolusIndex + 1)
            val index = ap550Pump.bolusIndex + 1
            aapsLogger.debug(LTag.PUMPCOMM, "发送获取大剂量日志的命令,序号为$index")
        } else {
            addParamInt32(ap550Pump.tempBasalIndex + 1)
            val index = ap550Pump.tempBasalIndex + 1
            aapsLogger.debug(LTag.PUMPCOMM, "发送获取临时基础率日志的命令, 序号为$index")
        }
    }

    override fun handleMessage(bytes: ByteArray) {

        aapsLogger.debug(LTag.PUMPCOMM, "收到获取大剂量/临时基础率日志命令的回复")
        if(bytes.isNotEmpty()){
            val packageSum = intFromBuffReverse(bytes, 0, 2)
            val packageNum = intFromBuffReverse(bytes, 2, 2)
            val logType = intFromBuff(bytes, 4,1)
            val logTypeString = when(logType){
                1 -> "大剂量日志"
                2 -> "临时基础率日志"
                else -> "未知日志"
            }
            if (packageSum <= 0 && logType == 2) {
                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum")
            } else if (packageSum <=0 && logType == 1) {
                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum")
                aapsLogger.debug(LTag.PUMPCOMM, "无大剂量日志,准备获取临时基础率日志")
                rxBus.send(EventGetOtherLog(2))
            } else {

                val lastIndex = intFromBuff(bytes, 6,4)

                if (logType == 1) {
                    ap550Pump.bolusIndex = lastIndex
                } else {
                    ap550Pump.tempBasalIndex = lastIndex
                }

                // 提取120字节的历史记录数据
                val logData = bytes.copyOfRange(16, 136)
                // 打印历史记录数据(16进制格式)
                val hexString = buildString {
                    for (i in logData.indices) {
                        append(String.format("%02X ", logData[i]))
                        if ((i + 1) % 16 == 0) append("\n") // 每16字节换行
                    }
                }

                val logParase = bumpLogParase.getLogString(logData, false)

                aapsLogger.debug(LTag.PUMPCOMM, "日志类型：$logTypeString, 总包数=$packageSum, 当前包数=$packageNum, 当前日志索引=$lastIndex, 日志长度=${logData.size}, 日志内容=\n$hexString")
                aapsLogger.debug(LTag.PUMPBTCOMM, logParase)


                if (packageSum == packageNum && logType == 1 ) {
                    aapsLogger.debug(LTag.PUMPCOMM, "大剂量日志接收完成,准备获取临时基础率日志")
                    rxBus.send(EventGetOtherLog(2))
                }
            }

        }
    }

}