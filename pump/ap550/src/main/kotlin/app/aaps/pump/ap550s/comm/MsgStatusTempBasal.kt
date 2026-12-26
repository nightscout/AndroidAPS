package app.aaps.pump.ap550s.comm

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.pump.ap550s.R
import app.aaps.core.interfaces.pump.PumpSync
import kotlin.math.abs
import kotlin.math.floor

class MsgStatusTempBasal(
    deps: Ap550MessageDeps
) : MessageBase(deps) {

    init {
        setCommand(0x0205)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    var isTempBasalInProgress = false
    var tempBasalPercent = 0
    var isAPSTempBasalInProgress = false
    var tempBasalTotalMin = 0
    var tempBasalRunningSeconds = 0
    var isManual = 0
    var maxPercent = 300

    override fun handleMessage(bytes: ByteArray) {
        isTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x01 == 0x01

        isAPSTempBasalInProgress = intFromBuff(bytes, 0, 1) and 0x02 == 0x02
        tempBasalPercent = intFromBuff(bytes, 1, 2)
        tempBasalTotalMin = intFromBuff(bytes, 3, 1) * 30
        tempBasalRunningSeconds = intFromBuff(bytes, 4, 3)
        isManual = intFromBuff(bytes, 7, 1)
        maxPercent = 300

        if (tempBasalPercent > maxPercent) {
            aapsLogger.debug(LTag.PUMPCOMM, "Temp basal percent limit: $tempBasalPercent")
            tempBasalPercent = maxPercent
        }
        tempBasalTotalMin = if (tempBasalTotalMin == 150) 15 else if (tempBasalTotalMin == 160) 30 else tempBasalTotalMin
        val tempBasalTotalSec = tempBasalTotalMin * 60
        val tempBasalRemainingMin = (tempBasalTotalSec - tempBasalRunningSeconds) / 60
        val tempBasalStart = if (isTempBasalInProgress) getDateFromSecAgo(tempBasalRunningSeconds) else 0
        val tempBasalDurationMs = T.mins(tempBasalTotalMin.toLong()).msecs()
        // When the start is already known in memory the comparison is pure in-memory. Otherwise the
        // previous DB record has to be looked up; that read is done in the coroutine below so the
        // BLE callback thread never blocks on persistenceLayer.
        val hadKnownStart = ap550Pump.tempBasalStart > 0
        if (isTempBasalInProgress && hadKnownStart && !isWithin3Sec(tempBasalStart)) {
            aapsLogger.debug(LTag.PUMPCOMM, "上一个tempBasalStart = ${ap550Pump.tempBasalStart}")
            ap550Pump.tempBasalStart = tempBasalStart
            ap550Pump.tempBasalPercent = tempBasalPercent
            ap550Pump.tempBasalDuration = tempBasalDurationMs
            aapsLogger.debug(LTag.PUMPCOMM, "New temp basal detected")
        } else if (!isTempBasalInProgress) {
            aapsLogger.debug(LTag.PUMPCOMM, "Temp basal stopped. Previous state: ${ap550Pump.isTempBasalInProgress}")
            ap550Pump.isTempBasalInProgress = false
        } else if (!hadKnownStart) {
            // Apply the pump-reported state synchronously so callers checking ap550Pump right after
            // sendMessage see the running TBR; the coroutine re-anchors the start to the existing DB
            // record if it turns out to be the same TBR.
            ap550Pump.tempBasalStart = tempBasalStart
            ap550Pump.tempBasalPercent = tempBasalPercent
            ap550Pump.tempBasalDuration = tempBasalDurationMs
            aapsLogger.debug(LTag.PUMPCOMM, "New temp basal detected")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "No change in temp basal. Current state: ${ap550Pump.isTempBasalInProgress}")
        }

        aapsLogger.debug(LTag.PUMPCOMM, "临时基础率状态-ap550Pump.tempBasalPercent = ${ap550Pump.tempBasalPercent}")

        if (isManual == 1) {    // 泵主动打临时基础率
            ap550Pump.isManual = 1
            if (isTempBasalInProgress) {
                // Fire-and-forget: handleMessage runs on the BLE callback thread, blocking here
                // would deadlock the whole GATT client (the reply queues behind this handler).
                // Only record what the pump does; the driver must never send insulin commands on its own.
                launchSync {
                    if (!hadKnownStart) {
                        anchorToExistingTempBasal(tempBasalStart, tempBasalPercent, tempBasalDurationMs)
                    }
                    pumpSync.syncTemporaryBasalWithPumpId(
                        tempBasalStart,
                        PumpRate(tempBasalPercent.toDouble()),
                        tempBasalDurationMs,
                        false,
                        PumpSync.TemporaryBasalType.NORMAL,
                        tempBasalStart,
                        PumpType.AP550S,
                        ap550Pump.serialNumber
                    )
                    ap550Pump.setIsManual(0)
                }
            }
        }else{                  // AAPS拉取泵上临时基础率
            ap550Pump.isManual = 0
            if (ap550Pump.isTempBasalInProgress) {    // 重连后，泵上临时基础率能够同步给AAPS
                launchSync {
                    if (!hadKnownStart) {
                        anchorToExistingTempBasal(tempBasalStart, tempBasalPercent, tempBasalDurationMs)
                    }
                    pumpSync.syncTemporaryBasalWithPumpId(
                        ap550Pump.tempBasalStart,
                        PumpRate(ap550Pump.tempBasalPercent.toDouble()),
                        ap550Pump.tempBasalDuration,
                        false,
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
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal percent: $tempBasalPercent")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal remaining min: $tempBasalRemainingMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal total min: $tempBasalTotalMin")
        aapsLogger.debug(LTag.PUMPCOMM, "Current temp basal start: " + dateUtil.dateAndTimeString(tempBasalStart))
    }

    private suspend fun anchorToExistingTempBasal(pumpStart: Long, percent: Int, durationMs: Long) {
        val last = persistenceLayer
            .getTemporaryBasalsStartingFromTimeToTime(pumpStart - 3000, pumpStart + 3000, true)
            .lastOrNull {
                it.ids.pumpType == PumpType.AP550S &&
                    it.ids.pumpSerial == ap550Pump.serialNumber &&
                    !it.isAbsolute &&
                    abs(pumpStart - it.timestamp) < 3000
            } ?: return
        ap550Pump.tempBasalStart = last.timestamp
        ap550Pump.tempBasalPercent = percent
        ap550Pump.tempBasalDuration = durationMs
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
