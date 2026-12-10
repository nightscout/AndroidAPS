package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.events.EventGetOtherLog

class MsgStopInjection(
    deps: Ap550MessageDeps,
    stopInjection: Int
) : MessageBase(deps) {

    var pumpInjectionStatus: Int = -1
    var controlResult: Int = -1

    init {
        setCommand(0x0A04)
        addParamByte(stopInjection.toByte())
        if (stopInjection == 0) {
            aapsLogger.debug(LTag.PUMPCOMM, "发送恢复注射的命令")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "发送暂停注射的命令")
        }
        addParamByte(0)
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到恢复/暂停注射命令的回复")
        // DCN20之前的泵未做报警状态检查
        // DCN20之后的泵才会回复以下信息
        pumpInjectionStatus = intFromBuff(bytes, 0, 1)
        controlResult = intFromBuff(bytes, 1, 1)
        if(controlResult == 0){
            aapsLogger.debug(LTag.PUMPCOMM, "控制失败，注射状态: $pumpInjectionStatus")
        }
        else{
            aapsLogger.debug(LTag.PUMPCOMM, "控制成功，注射状态: $pumpInjectionStatus")
        }
    }

}