package app.aaps.pump.ap550s.comm

import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550IntNonKey
import kotlinx.coroutines.runBlocking
import org.joda.time.DateTime


class MsgCfgChangeRecordSync(
    deps: Ap550MessageDeps,
    index: Int
) : MessageBase(deps) {
    init {
        setCommand(0x0A09)
        addParamInt32(index)
        aapsLogger.debug(LTag.PUMPCOMM, "Get pump config change record from $index")
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "pump config change record index is upload")
        if(bytes.isNotEmpty()){
            val year = intFromBuff(bytes, 0, 1)
            val month = intFromBuff(bytes, 1, 1)
            val day = intFromBuff(bytes, 2, 1)
            val hour = intFromBuff(bytes, 3, 1)
            val minute = intFromBuff(bytes, 4, 1)
            val second = intFromBuff(bytes, 5, 1)

            val flag = intFromBuff(bytes, 6, 1)
            val res = intFromBuff(bytes, 7, 1)
            val value = intFromBuff(bytes, 8, 4)
            val index = intFromBuff(bytes, 14, 4)

            if(flag == 0x00) {
                aapsLogger.debug(LTag.PUMPCOMM,"config change record sync over")
            }
            else {
                val time = DateTime(
                    2000+intFromBuff(bytes, 0, 1),  // year
                    intFromBuff(bytes, 1, 1),  // month
                    intFromBuff(bytes, 2, 1),  // day
                    intFromBuff(bytes, 3, 1),  // hours
                    intFromBuff(bytes, 4, 1),  // minutes
                    intFromBuff(bytes, 5, 1),  // seconds
                ).millis
                aapsLogger.debug(LTag.PUMPCOMM, "config change record[${index}]: ${year}/${month}/${day} ${hour}:${minute}:${second} flag:${flag} res:${res} value:${value}")
                // 更新复位充盈历史记录索引
                ap550Pump.cfgchangeIndex = index + 1
                preferences.put(Ap550IntNonKey.PumpConfigChangeRecordIndex, index + 1)
                if(flag == 25 || flag == 17 || flag == 28){
                    val notes = when(flag){
                        17 -> "PUMP"
                        25 -> "OTHER"
                        28 -> "AAPS"
                        else -> "UNKNOWN"
                    }
                    if(res == 0){
                        // 暂停注射
                        runBlocking {
                            pumpSync.insertTherapyEventIfNewWithTimestamp(
                                timestamp = time,
                                type = TE.Type.PUMP_SUSPENDED,
                                note = notes,
                                pumpId = null,
                                pumpType = PumpType.AP550S,
                                pumpSerial = ap550Pump.serialNumber
                            )
                        }
                    } else if(res == 1){
                        // 恢复注射
                        runBlocking {
                            pumpSync.insertTherapyEventIfNewWithTimestamp(
                                timestamp = time,
                                type = TE.Type.PUMP_RESUMED,
                                note = notes,
                                pumpId = null,
                                pumpType = PumpType.AP550S,
                                pumpSerial = ap550Pump.serialNumber
                            )
                        }
                    }
                    aapsLogger.debug(LTag.PUMPCOMM, "泵上输注状态, 状态 = ${if (res == 0) "暂停" else "恢复"}, 备注 = $notes")
                }
            }
        }
    }
}
