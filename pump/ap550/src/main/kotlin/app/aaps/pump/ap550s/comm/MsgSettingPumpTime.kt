package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import java.util.*

class MsgSettingPumpTime(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x320A)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        // pumpTimestamp 含 DST gap 处理
        val time = pumpTimestamp(
            2000 + intFromBuff(bytes, 5, 1),
            intFromBuff(bytes, 4, 1),
            intFromBuff(bytes, 3, 1),
            intFromBuff(bytes, 2, 1),
            intFromBuff(bytes, 1, 1),
            intFromBuff(bytes, 0, 1)
        )
        aapsLogger.debug(LTag.PUMPCOMM, "Pump time: " + dateUtil.dateAndTimeString(time) + " Phone time: " + Date())
        ap550Pump.setPumpTime(time)
    }

    override fun handleMessageNotReceived() {
        super.handleMessageNotReceived()
        ap550Pump.resetPumpTime()
    }
}