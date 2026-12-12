package app.aaps.pump.ap550s.comm

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpInsulin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import app.aaps.pump.ap550s.events.EventHypoglycemiaAlertCheck
import app.aaps.pump.ap550s.R
import app.aaps.pump.ap550s.events.EventBolusChange
import kotlin.math.abs
import kotlin.math.min

class MsgBolusPumpSendSyn(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0106)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        var deliveredInsulin = intFromBuff(bytes, 0, 2) / 1000.0
        val maxBolusLimit = if(ap550Pump.maxBolus>0.5) {
            min(ap550Pump.maxBolus, 25.0)
        }else{
            25.0
        }
        val constrainInsulin = min(deliveredInsulin, maxBolusLimit)
        if(abs(deliveredInsulin - constrainInsulin)>0.05){
            deliveredInsulin = constrainInsulin
        }
        ap550Pump.lastBolusTime = dateUtil.now()
        ap550Pump.lastBolusAmount = deliveredInsulin
        rxBus.send(EventBolusChange())
        rxBus.send(EventHypoglycemiaAlertCheck())   // 泵上打完大剂量后触发低血糖风险检查，确保要在存储大剂量数据之前
        if (deliveredInsulin > 0) {
            // 泵上打完大剂量后泵上大剂量同步的方式做兼容：
            // (1) DCN18及以上从泵上主动拉取
            // (2) DCN18以下保留原方案主动存（存在大剂量重复的风险）
            if (ap550Pump.pumpVersionString != rh.gs(R.string.ap550_version_before_DCN18)) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "DCN18的泵，pumpVersionString=${ap550Pump.pumpVersionString}")
                // 通过发送拉取泵上大剂量命令的方式获取泵上大剂量
                // handleMessage 在 BLE 回调线程上执行，getBolusRecord 内部 sendMessage 会阻塞等待锁和泵回复，
                // 会卡死 GATT 回调队列导致泵的回复无法送达（表现为多条指令 Reply not received），必须 fire-and-forget
                scope.launch { ap550PumpPlugin.getBolusRecord() }

            } else {
                runBlocking {
                    pumpSync.syncBolusWithPumpId(
                    System.currentTimeMillis(),
                    PumpInsulin(deliveredInsulin),
                    BS.Type.NORMAL,
                    ap550Pump.bolusingBolusId,
                    PumpType.AP550S,
                    ap550Pump.serialNumber
                    )
                }
            }
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "ap550Pump.lastBolusAmount = ${ap550Pump.lastBolusAmount}")
    }
}