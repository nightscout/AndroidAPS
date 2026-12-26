package app.aaps.pump.ap550s.comm

import android.annotation.SuppressLint
import android.widget.Toast
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.ap550s.R
import kotlin.math.abs
import kotlin.math.floor

class MsgStatusTempBasalAbsolute(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x020d)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    var isTempBasalInProgress = false

    @SuppressLint("StringFormatInvalid")
    override fun handleMessage(bytes: ByteArray) {
        isTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x01 == 0x01
        val isAPSTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x02 == 0x02
        var tempBasalAbsolute = intFromBuff32(bytes, 1)/1000.0
        var tempBasalTotalMin = intFromBuff(bytes, 5, 1) * 30
        tempBasalTotalMin = if (tempBasalTotalMin == 150) 15 else if (tempBasalTotalMin == 160) 30 else tempBasalTotalMin
        val tempBasalTotalSec = tempBasalTotalMin * 60
        val tempBasalRunningSeconds = intFromBuff(bytes, 6, 3)
        val tempBasalRemainingMin = (tempBasalTotalSec - tempBasalRunningSeconds) / 60
        val tempBasalStart = if (isTempBasalInProgress) getDateFromSecAgo(tempBasalRunningSeconds) else 0
        val tempBasalDurationMs = T.mins(tempBasalTotalMin.toLong()).msecs()
        val isManual = intFromBuff(bytes, 9, 1)
        // When the start is already known in memory the comparison is pure in-memory. Otherwise the
        // previous DB record has to be looked up; that read is done in the coroutine below so the
        // BLE callback thread never blocks on persistenceLayer.
        val hadKnownStart = ap550Pump.tempBasalStart > 0
        if (isTempBasalInProgress && hadKnownStart && !isWithin3Sec(tempBasalStart)) {
            aapsLogger.debug(LTag.PUMPCOMM, "上一个tempBasalStart = ${ap550Pump.tempBasalStart}")
            ap550Pump.tempBasalStart = tempBasalStart
            ap550Pump.tempBasalAbsolute = tempBasalAbsolute
            ap550Pump.tempBasalDuration = tempBasalDurationMs
            ap550Pump.tempBasalPercent = 0 //重置tempBasalPercent，防止上一个百分比临时基础率打完，再次设置一个绝对值临时基础率，tempBasalPercent没有被重置，ap550Pump.temporaryBasalToString()得到的值是错的
            aapsLogger.debug(LTag.PUMPCOMM, "New temp basal detected")
        } else if (!isTempBasalInProgress) {
            aapsLogger.debug(LTag.PUMPCOMM, "Temp basal stopped. Previous state: ${ap550Pump.isTempBasalInProgress}")
            ap550Pump.isTempBasalInProgress = false
        } else if (!hadKnownStart) {
            // Apply the pump-reported state synchronously so callers checking ap550Pump right after
            // sendMessage see the running TBR; the coroutine re-anchors the start to the existing DB
            // record if it turns out to be the same TBR.
            ap550Pump.tempBasalStart = tempBasalStart
            ap550Pump.tempBasalAbsolute = tempBasalAbsolute
            ap550Pump.tempBasalDuration = tempBasalDurationMs
            ap550Pump.tempBasalPercent = 0
            aapsLogger.debug(LTag.PUMPCOMM, "New temp basal detected")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "No change in temp basal. Current state: ${ap550Pump.isTempBasalInProgress}")
        }

        if (isManual == 1) {    // 泵主动打临时基础率
            ap550Pump.isManual = 1
            if (isTempBasalInProgress) {
                // Fire-and-forget: handleMessage runs on the BLE callback thread, blocking here
                // would deadlock the whole GATT client (the reply queues behind this handler).
                // Only record what the pump does; the driver must never send insulin commands on its own.
                launchSync {
                    if (!hadKnownStart) {
                        anchorToExistingTempBasal(tempBasalStart)
                    }
                    pumpSync.syncTemporaryBasalWithPumpId(
                        tempBasalStart,
                        PumpRate(tempBasalAbsolute),
                        tempBasalDurationMs,
                        true,
                        PumpSync.TemporaryBasalType.NORMAL,
                        tempBasalStart,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    )
                    ap550Pump.setIsManual(0)
                }
            }
        }else{
            ap550Pump.isManual = 0
            if (ap550Pump.isTempBasalInProgress) {     // 重连后，泵上临时基础率能够同步给AAPS，只针对正在运行的临时基础率
                launchSync {
                    if (!hadKnownStart) {
                        anchorToExistingTempBasal(tempBasalStart)
                    }
                    pumpSync.syncTemporaryBasalWithPumpId(
                        ap550Pump.tempBasalStart,
                        PumpRate(ap550Pump.tempBasalAbsolute),
                        ap550Pump.tempBasalDuration,
                        true,
                        PumpSync.TemporaryBasalType.NORMAL,
                        ap550Pump.tempBasalStart,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    )
                }
            }
        }

        aapsLogger.debug(LTag.PUMPCOMM, "Is temp basal running: $isTempBasalInProgress")
        aapsLogger.debug(LTag.PUMPCOMM, "Is APS temp basal running: $isAPSTempBasalInProgress")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal: $tempBasalAbsolute")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal remaining min: $tempBasalRemainingMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal total min: $tempBasalTotalMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal start: " + dateUtil.dateAndTimeString(tempBasalStart))
    }

    private suspend fun anchorToExistingTempBasal(pumpStart: Long) {
        val last = persistenceLayer
            .getTemporaryBasalsStartingFromTimeToTime(pumpStart - 3000, pumpStart + 3000, true)
            .lastOrNull {
                it.ids.pumpType == PumpType.AP550S &&
                    it.ids.pumpSerial == ap550Pump.serialNumber &&
                    it.isAbsolute &&
                    abs(pumpStart - it.timestamp) < 3000
            } ?: return
        ap550Pump.tempBasalStart = last.timestamp
        ap550Pump.tempBasalAbsolute = last.rate
        ap550Pump.tempBasalDuration = last.duration
    }

    private fun getDateFromSecAgo(tempBasalAgoSecs: Int): Long {
        return (floor(dateUtil.now() / 1000.0) - tempBasalAgoSecs).toLong() * 1000
    }

    // because there is no fixed timestamp of start allow update of tbr only if tbr start differs more
//    private fun isWithin3Sec(newStart: Long) = abs(newStart - ap550Pump.tempBasalStart) < 3000
    private fun isWithin3Sec(newStart: Long): Boolean {
        return abs(newStart - ap550Pump.tempBasalStart) < 3000
    }
}
