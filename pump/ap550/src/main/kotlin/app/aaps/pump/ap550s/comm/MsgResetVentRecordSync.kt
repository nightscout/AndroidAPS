package app.aaps.pump.ap550s.comm
import android.annotation.SuppressLint
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.keys.Ap550IntNonKey
import kotlinx.coroutines.runBlocking
import org.joda.time.DateTime


class MsgResetVentRecordSync(
    deps: Ap550MessageDeps,
    index: Int
) : MessageBase(deps) {

    init {
        setCommand(0x0A07)
        addParamInt32(index)
        aapsLogger.debug(LTag.PUMPCOMM, "Get pump reset and vent record from $index")
    }

    @SuppressLint("DefaultLocale")
    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "pump reset and vent record index is upload")
        if(bytes.isNotEmpty()){
            // sp.putBoolean("IsGetLogIndex", true)
            val year = intFromBuff(bytes, 0, 1)
            val month = intFromBuff(bytes, 1, 1)
            val day = intFromBuff(bytes, 2, 1)
            val hour = intFromBuff(bytes, 3, 1)
            val minute = intFromBuff(bytes, 4, 1)
            val second = intFromBuff(bytes, 5, 1)

            val type = intFromBuff(bytes, 6, 1)
            val value = intFromBuff(bytes, 7, 1)
            val index = intFromBuff(bytes, 8, 4)
            if(type == 0x00) {
                aapsLogger.debug(LTag.PUMPCOMM,"record sync over")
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
                aapsLogger.debug(LTag.PUMPCOMM, "reset vent record[${index}]: ${year}/${month}/${day} ${hour}:${minute}:${second} type:${type} value:${value}")
                // 更新复位充盈历史记录索引
                ap550Pump.ventIndex = index + 1
                preferences.put(Ap550IntNonKey.PumpResetAndVentRecordIndex, index + 1)
                // 增加复位充盈历史记录条目至护理记录中
                val notes = when(type){
                    0x07 -> rh.gs(app.aaps.pump.ap550s.R.string.pump_fixed_vent_record, value/10.0)
                    0x08 -> rh.gs(app.aaps.pump.ap550s.R.string.pump_reset_vent_record)
                    0x0D -> rh.gs(app.aaps.pump.ap550s.R.string.pump_vent_without_reset_record)
                    else -> ""
                }

                aapsLogger.debug(LTag.PUMPCOMM, "充盈，时间：${dateUtil.dateAndTimeAndSecondsString(time)}，备注：${notes}")
runBlocking {
                    pumpSync.insertTherapyEventIfNewWithTimestamp(
                                        timestamp = time,
                                        type = TE.Type.PUMP_VENT,
                                        note = notes,
                                        pumpId = if (type == 0x07) value.toLong() else null,  // 如果是定量充盈的话，使用pumpId传入充盈的值
                                        pumpType = PumpType.AP550S,
                                        pumpSerial = ap550Pump.serialNumber
                                    )
                }
            }
        }
    }
}
