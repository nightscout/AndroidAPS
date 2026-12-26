package app.aaps.pump.ap550s.comm
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550IntNonKey
import app.aaps.pump.ap550s.events.EventGetCfgChangeRecord

class MsgCfgChangeIndexSync(
    deps: Ap550MessageDeps,
) : MessageBase(deps) {

    init {
        setCommand(0x0A08)
        aapsLogger.debug(LTag.PUMPCOMM, "Get pump config change record index")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "pump config change record index is update")
        if(bytes.isNotEmpty()){
            // sp.putBoolean("IsGetLogIndex", true)
            val index = intFromBuff(bytes, 0, 4)
            aapsLogger.debug(LTag.PUMPCOMM, "pump config change record index = : ${index}")
            // 将索引存入SP中，并将此变量复位
            if (ap550Pump.pumpIsFirstBindForCfgChangeRecord == true) {
                ap550Pump.pumpIsFirstBindForCfgChangeRecord = false
                preferences.put(Ap550IntNonKey.PumpConfigChangeRecordIndex, index)
                aapsLogger.debug(LTag.PUMPCOMM, "pump is firstly bind, reset the CFG Change index in SP ${preferences.get(Ap550IntNonKey.PumpConfigChangeRecordIndex)}")
            }
            else {
                aapsLogger.debug(LTag.PUMPCOMM, "AAPS receive cfg change index, in SP = ${preferences.get(Ap550IntNonKey.PumpConfigChangeRecordIndex)}, Pump index = ${index}")
                // 非首次绑定，获取存储于SP的索引与泵上传的索引进行对比，若SP中的更小，则需要同步历史记录
                if (preferences.get(Ap550IntNonKey.PumpConfigChangeRecordIndex) < index) {
                    rxBus.send(EventGetCfgChangeRecord(preferences.get(Ap550IntNonKey.PumpConfigChangeRecordIndex)))
                }
            }
        }
    }
}
