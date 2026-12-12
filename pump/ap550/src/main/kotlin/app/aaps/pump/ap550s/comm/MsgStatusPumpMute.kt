package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.pump.ap550s.events.EventAP550NewStatus

class MsgStatusPumpMute(
    deps: Ap550MessageDeps,
) : MessageBase(deps) {

    init {
        setCommand(0x0A0B)
    }

    override fun handleMessage(bytes: ByteArray) {
        aapsLogger.debug(LTag.PUMPCOMM, "收到泵静音和报警状态的回复")
        val pump_mute = intFromBuff(bytes, 0, 1)
        val pump_alarm_type = intFromBuff(bytes, 1, 1)
        aapsLogger.debug(LTag.PUMPCOMM, "静音状态: $pump_mute" + "报警类型: $pump_alarm_type")
        if(pump_mute == 1) {
            ap550Pump.pumpMuteStatus = true
        }
        else {
            ap550Pump.pumpMuteStatus = false
        }
        // 发送消息更新UI
        rxBus.send(EventAP550NewStatus())
    }
}