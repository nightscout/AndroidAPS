package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import kotlinx.coroutines.runBlocking
import app.aaps.pump.ap550s.events.EventAlarmListToXiaozhi

class MsgErrorArray(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0602)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val alarm = bytes.joinToString(" ") { String.format("%02X", it) }
        aapsLogger.debug(LTag.PUMPCOMM, "MsgErrorArray: $alarm")
        // nsUpload.uploadError(errorString)
//            pumpSync.insertAnnouncement(alarm, null, ap550Pump.pumpType(), ap550Pump.serialNumber)
        if(ap550Pump.pumpVersionCode1 >= 22){   // DCN16 版本报警会进行透传
            rxBus.send(EventAlarmListToXiaozhi(bytes))   // 透传给小智
//            pumpSync?.insertAnnouncement("20 大剂量输注过程中通讯异常，输注中断", null, ap550Pump!!.pumpType(), ap550Pump!!.serialNumber)
            // 泵存在报警，检查列表是否需要清空
            if (ap550Pump.injectingErrorCode != 0) {
                aapsLogger.debug(LTag.PUMPCOMM, "pump alarm code: ${ap550Pump.injectingErrorCode}")
                when (ap550Pump.injectingErrorCode) {
                    // 电机异常
                    3 -> {
                        if (bytes[3].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                    // 电量耗尽
                    4 -> {
                        if (bytes[0].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                    // 药量耗尽
                    5 -> {
                        if (bytes[1].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                    // 管路堵塞
                    6 -> {
                        if (bytes[2].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                    // 储药器空
                    7 -> {
                        if (bytes[2].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                    // 管路脱落
                    8 -> {
                        if (bytes[2].toInt() == 0) {
                            ap550Pump.injectingErrorCode = 0
                        }
                    }
                }
            }
        }
        if (ap550Pump.pumpVersionCode1 >= 24) { // DCN20 上传实时压力和堵管压力
            var pipe_pressure = intFromBuff(bytes, 7, 1) * 10 + 500
            var block_pressure = intFromBuff(bytes, 5, 2)
            aapsLogger.debug(LTag.PUMPCOMM, "current pump pipe pressure: $pipe_pressure mV, pump block pressure: $block_pressure mV" )
        }
    }
}