package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.keys.interfaces.TextRef
import kotlinx.coroutines.runBlocking
import app.aaps.pump.ap550s.events.EventBolusChange
import app.aaps.pump.ap550s.R

class MsgError(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0601)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val errorCode = intFromBuff(bytes, 0, 1)
        ap550Pump.bolusProgressLastTimeStamp = System.currentTimeMillis()
        var errorString = ""
        when (errorCode) {
            1 -> errorString = rh.gs(R.string.deliver_treatment_error_code_04) // 电量耗尽
            2 -> errorString = rh.gs(R.string.deliver_treatment_error_code_03) // 电机异常
            3 -> errorString = rh.gs(R.string.deliver_treatment_error_code_05) // 药量耗尽
            4 -> errorString = rh.gs(R.string.deliver_treatment_error_code_06) // 管路堵塞
            5 -> errorString = rh.gs(R.string.deliver_treatment_error_code_07) // 储药器为空
            6 -> errorString = rh.gs(R.string.deliver_treatment_error_code_08) // 管路脱落
            7 -> errorString = rh.gs(R.string.deliver_treatment_error_code_10) // 电量低
            8 -> errorString = rh.gs(R.string.deliver_treatment_error_code_11) // 药量低
        }
        when (errorCode) {
            1 -> ap550Pump.injectingErrorCode = 4 // 电量耗尽
            2 -> ap550Pump.injectingErrorCode = 3 // 电机异常
            3 -> ap550Pump.injectingErrorCode = 5 // 药量耗尽
            4 -> ap550Pump.injectingErrorCode = 6 // 管路堵塞
            5 -> ap550Pump.injectingErrorCode = 7 // 储药器为空
            6 -> ap550Pump.injectingErrorCode = 8 // 管路脱落
        }
        if (errorCode < 7) { // bolus delivering stopped
            ap550Pump.bolusStopped = true
            rxBus.send(EventBolusChange())
            failed = true
            // Show the pump error in the running bolus dialog; percent and delivered stay as reported.
            bolusProgressData.updateProgress(
                bolusProgressData.state.value?.percent ?: 0,
                TextRef.Literal(errorString),
                bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0)
            )
        }else{
            failed = false
        }
        ap550Pump.scanStatusRecord(errorString)
        aapsLogger.debug(LTag.PUMPCOMM, "Error detected: $errorString")
        // nsUpload.uploadError(errorString)
        if(ap550Pump.pumpVersionCode1==0 || ap550Pump.pumpVersionCode1==21){   // DCN15 版本才会以通用报警方式发送
            runBlocking { pumpSync.insertAnnouncement(errorString, pumpId = null, pumpType = ap550Pump.pumpType(), pumpSerial = ap550Pump.serialNumber) }
        }
    }
}