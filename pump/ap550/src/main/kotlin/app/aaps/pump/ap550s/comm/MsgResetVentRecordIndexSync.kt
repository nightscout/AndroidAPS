package app.aaps.pump.ap550s.comm
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550IntNonKey
import app.aaps.pump.ap550s.events.EventGetResetVentRecord

class MsgResetVentRecordIndexSync(
    deps: Ap550MessageDeps,
) : MessageBase(deps) {

    init {
        setCommand(0x0A06)
        aapsLogger.debug(LTag.PUMPCOMM, "Get pump reset and vent record index")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "pump reset and vent record index is update")
        if(bytes.isNotEmpty()){
            // sp.putBoolean("IsGetLogIndex", true)
            val index = intFromBuff(bytes, 0, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "pump reset and vent record index = : ${index}")
            // 将索引存入SP中，并将此变量复位

            if (ap550Pump.pumpIsFirstBindForVentResetRecord == true) {
                ap550Pump.pumpIsFirstBindForVentResetRecord = false
                preferences.put(Ap550IntNonKey.PumpResetAndVentRecordIndex, index)
                aapsLogger.debug(LTag.PUMPCOMM, "pump is firstly bind, reset the Vent Reset index in SP ${preferences.get(Ap550IntNonKey.PumpResetAndVentRecordIndex)}")
            }
            else {
                aapsLogger.debug(LTag.PUMPCOMM, "AAPS receive vent reset index, in SP = ${preferences.get(Ap550IntNonKey.PumpResetAndVentRecordIndex)}, Pump index = ${index}")
                // 非首次绑定，获取存储于SP的索引与泵上传的索引进行对比，若SP中的更小，则需要同步历史记录
                if (preferences.get(Ap550IntNonKey.PumpResetAndVentRecordIndex) < index) {
                    rxBus.send(EventGetResetVentRecord(preferences.get(Ap550IntNonKey.PumpResetAndVentRecordIndex)))
                }
            }
        }
    }
}
