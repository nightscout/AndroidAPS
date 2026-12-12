package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import java.util.*


class MsgSettingBasalProfileAll(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x3206)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        ap550Pump.pumpProfiles = Array(4) { Array(48) { 0.0 } }
        if (ap550Pump.basal48Enable) {
            for (profile in 0..3) {
                val position = intFromBuff(bytes, 107 * profile, 1)
                for (index in 0..47) {
                    var basal = intFromBuff(bytes, 107 * profile + 2 * index + 1, 2)
                    if (basal < 10) basal = 0
                    ap550Pump.pumpProfiles!![position][index] = basal / 100 / 24.0 // in units/day
                }
            }
        } else {
            for (profile in 0..3) {
                val position = intFromBuff(bytes, 49 * profile, 1)
                aapsLogger.debug(LTag.PUMPCOMM, "position $position")
                for (index in 0..23) {
                    var basal = intFromBuff(bytes, 59 * profile + 2 * index + 1, 2)
                    if (basal < 10) basal = 0
                    aapsLogger.debug(LTag.PUMPCOMM, "position $position index $index")
                    ap550Pump.pumpProfiles!![position][index] = basal / 100 / 24.0 // in units/day
                }
            }
        }
        if (ap550Pump.basal48Enable) {
            for (profile in 0..3) {
                for (index in 0..23) {
                    aapsLogger.debug(LTag.PUMPCOMM, "Basal profile " + profile + ": " + String.format(Locale.ENGLISH, "%02d", index) + "h: " + ap550Pump.pumpProfiles!![profile][index])
                }
            }
        } else {
            for (profile in 0..3) {
                for (index in 0..47) {
                    aapsLogger.debug(LTag.PUMPCOMM, "Basal profile " + profile + ": " + String.format(Locale.ENGLISH, "%02d", index / 2) +
                        ":" + String.format(Locale.ENGLISH, "%02d", index % 2 * 30) + " : " +
                        ap550Pump.pumpProfiles!![profile][index])
                }
            }
        }
    }
}