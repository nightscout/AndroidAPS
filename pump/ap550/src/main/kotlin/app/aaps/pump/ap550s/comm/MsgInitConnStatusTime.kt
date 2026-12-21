package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag


class MsgInitConnStatusTime(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0301)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        // Need 6-byte frame header + 6-byte timestamp + 4 version bytes + 4 CRC/tail bytes.
        if (bytes.size < 20) {
            failed = true
            aapsLogger.debug(LTag.PUMPCOMM, "InitConnStatusTime reply too short: ${bytes.size} bytes")
            return
        }
        val time = dateTimeSecFromBuff(bytes, 0)
        val versionCode1 = intFromBuff(bytes, 6, 1)
        val versionCode2 = intFromBuff(bytes, 7, 1)
        val versionCode3 = intFromBuff(bytes, 8, 1)
        val versionCode4 = intFromBuff(bytes, 9, 1)
        ap550Pump.pumpVersionCode1 = versionCode1
        ap550Pump.pumpVersionCode2 = versionCode2
        ap550PumpPlugin.pumpDescription.maxTempPercent = 300

        aapsLogger.debug(LTag.PUMPCOMM, "Pump time: " + dateUtil.dateAndTimeString(time))
        aapsLogger.debug(LTag.PUMPCOMM, "Version code1: $versionCode1")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code2: $versionCode2")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code3: $versionCode3")
        aapsLogger.debug(LTag.PUMPCOMM, "Version code4: $versionCode4")
        aapsLogger.debug(LTag.PUMPCOMM, "MsgInitConnStatusTime Version: ${ap550Pump.pumpVersionCode1}${ap550Pump.pumpVersionCode2}")
    }
}