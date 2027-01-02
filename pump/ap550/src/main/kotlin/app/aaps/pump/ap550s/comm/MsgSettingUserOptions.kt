package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import java.util.*

class MsgSettingUserOptions(
    deps: Ap550MessageDeps
) : MessageBase(deps) {


    init {
        setCommand(0x320B)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(packet: ByteArray) {
        val bytes = getDataBytes(packet, packet.size - 10)
        ap550Pump.userOptionsFrompump = Arrays.copyOf(bytes, bytes!!.size) // saving pumpDataBytes to use it in MsgSetUserOptions
        for (pos in bytes.indices) {
            aapsLogger.debug(LTag.PUMPCOMM, "[" + pos + "]" + bytes[pos])
        }
        ap550Pump.timeDisplayType24 = bytes[0].toInt() == 0 // 0 -> 24h 1 -> 12h
        ap550Pump.buttonScrollOnOff = bytes[1] == 1.toByte() // 1 -> ON, 0-> OFF
        ap550Pump.beepAndAlarm = bytes[2].toInt() // 1 -> Sound on alarm 2-> Vibrate on alarm 3-> Both on alarm 5-> Sound + beep 6-> vibrate + beep 7-> both + beep Beep adds 4
        ap550Pump.lcdOnTimeSec = bytes[3].toInt()
        ap550Pump.backlightOnTimeSec = bytes[4].toInt()
        ap550Pump.selectedLanguage = bytes[5].toInt() // on DanaRv2 is that needed ?
        ap550Pump.units = bytes[8].toInt()
        ap550Pump.shutdownHour = bytes[9].toInt()
        ap550Pump.lowReservoirRate = bytes[32].toInt()
        /* int selectableLanguage1 = bytes[10];
        int selectableLanguage2 = bytes[11];
        int selectableLanguage3 = bytes[12];
        int selectableLanguage4 = bytes[13];
        int selectableLanguage5 = bytes[14];
        */
        aapsLogger.debug(LTag.PUMPCOMM, "timeDisplayType24: " + ap550Pump.timeDisplayType24)
        aapsLogger.debug(LTag.PUMPCOMM, "Button scroll: " + ap550Pump.buttonScrollOnOff)
        aapsLogger.debug(LTag.PUMPCOMM, "BeepAndAlarm: " + ap550Pump.beepAndAlarm)
        aapsLogger.debug(LTag.PUMPCOMM, "screen timeout: " + ap550Pump.lcdOnTimeSec)
        aapsLogger.debug(LTag.PUMPCOMM, "BackLight: " + ap550Pump.backlightOnTimeSec)
        aapsLogger.debug(LTag.PUMPCOMM, "Selected language: " + ap550Pump.selectedLanguage)
        aapsLogger.debug(LTag.PUMPCOMM, "Units: " + ap550Pump.units)
        aapsLogger.debug(LTag.PUMPCOMM, "Shutdown: " + ap550Pump.shutdownHour)
        aapsLogger.debug(LTag.PUMPCOMM, "Low reservoir: " + ap550Pump.lowReservoirRate)
    }

    private fun getDataBytes(bytes: ByteArray?, len: Int): ByteArray? {
        if (bytes == null) {
            return null
        }
        val ret = ByteArray(len)
        System.arraycopy(bytes, 6, ret, 0, len)
        return ret
    }
}