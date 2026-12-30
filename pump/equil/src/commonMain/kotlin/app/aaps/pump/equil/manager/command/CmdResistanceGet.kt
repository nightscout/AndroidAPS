package app.aaps.pump.equil.manager.command

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.manager.AESUtil
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.pump.equil.manager.Utils
import kotlin.time.Clock

class CmdResistanceGet(
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    equilManager: EquilManager
) : BaseSetting(Clock.System.now().toEpochMilliseconds(), aapsLogger, preferences, equilManager) {

    init {
        port = "1515"
    }

    override fun getFirstData(): ByteArray {
        val indexByte = Utils.intToBytes(pumpReqIndex)
        val data2 = byteArrayOf(0x02, 0x02)
        val data = Utils.concat(indexByte, data2)
        pumpReqIndex++
        return data
    }

    override fun getNextData(): ByteArray {
        val indexByte = Utils.intToBytes(pumpReqIndex)
        val data2 = byteArrayOf(0x00, 0x02, 0x01)
        val data = Utils.concat(indexByte, data2)
        pumpReqIndex++
        return data
    }

    override fun decodeConfirmData(data: ByteArray) {
        val value = Utils.bytesToInt(data[7], data[6])
        val resistanceThreshold = equilManager.getResistanceThreshold()
        if (resistanceThreshold == null) {
            // A pump AAPS does not support: its threshold is not known. "Not reached" would make the fill push on, so
            // the read fails and the fill stops.
            aapsLogger.error(LTag.PUMPCOMM, "CmdResistanceGet: resistance=$value, no threshold, the pump is not supported")
            enacted = false
            failed = true
            wake()
            return
        }
        enacted = value >= resistanceThreshold
        aapsLogger.debug(
            LTag.PUMPCOMM,
            "CmdResistanceGet: resistance=$value, threshold=$resistanceThreshold, enacted=$enacted (pin ${if (enacted) "REACHED" else "NOT reached"} piston)"
        )
        // Last, after enacted: the wait for the answer ends as soon as it sees the flag.
        cmdSuccess = true
        wake()
    }

    override fun decodeConfirm(): EquilResponse? {
        val equilCmdModel = decodeModel()
        runCode = equilCmdModel.code
        val content = AESUtil.decrypt(equilCmdModel, Utils.hexStringToBytes(runPwd!!))
        aapsLogger.debug(LTag.PUMPBTCOMM, "${this::class.simpleName} answer: $content")
        decodeConfirmData(Utils.hexStringToBytes(content))
        //val data: ByteArray? = getNextData()
        //val equilCmdModel2 = AESUtil.aesEncrypt(Utils.hexStringToBytes(runPwd), data)
        //        return responseCmd(equilCmdModel2, port + runCode,true);
        return null
    }

    override fun getEventType(): EquilHistoryRecord.EventType? = null
}
