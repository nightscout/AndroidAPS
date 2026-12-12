package app.aaps.pump.diaconn

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import kotlin.math.max

/**
 * After a status read, AAPS and the Diaconn G8 must agree on the temp basal, as the Dana drivers check it.
 *
 * A real G8 goes back to its temp basal when the user starts the insulin again after a stop on the pump, and keeps the
 * end it had (2026-11-11). AAPS had cut the temp basal at the stop, so it counted the base rate while the pump gave the
 * temp basal.
 */
object DiaconnTempBasalSync {

    /**
     * Brings the AAPS record in line with the pump status read at [now]. A stop of the pump is not compared here: its
     * own record (`PumpSuspendSync`) covers it.
     *
     * @param pumpRuns the pump runs a temp basal of [rate] U/h from [pumpStart] to [pumpEnd]
     * @param notBefore the end of the last stop on the pump, from its history, or 0 when not known. A temp basal the pump
     * runs is recorded only from there: the part before it is recorded already, or was the stop.
     * @param logStart the start record of the temp basal the pump runs, from the pump log the driver has read, or null.
     * Recorded again as the history read recorded it, AAPS puts back what only a pump change ended: the same pump paired
     * again.
     */
    suspend fun followStatus(
        pumpSync: PumpSync,
        aapsLogger: AAPSLogger,
        pumpRuns: Boolean,
        pumpStart: Long,
        pumpEnd: Long,
        rate: Double,
        notBefore: Long,
        logStart: DiaconnLogStart?,
        now: Long,
        serial: String
    ) {
        val recorded = pumpSync.expectedPumpState().temporaryBasal
        if (recorded?.type == PumpSync.TemporaryBasalType.PUMP_SUSPEND) return
        if (pumpRuns && recorded == null) {
            // A start before the last stop on the pump was cut by the stop: only the part after it is missing.
            if (logStart != null && logStart.timestamp >= notBefore && recordAgain(pumpSync, aapsLogger, logStart, serial)) return
            // With no stop known, only from now: an earlier start could lie over a record AAPS has already.
            val start = if (notBefore > 0) max(pumpStart, notBefore) else now
            if (start >= pumpEnd) return
            aapsLogger.debug(LTag.PUMP, "The pump runs a temp basal of $rate U/h that AAPS does not have, recording it from $start until $pumpEnd")
            pumpSync.syncTemporaryBasalWithPumpId(
                timestamp = start,
                rate = PumpRate(rate),
                duration = pumpEnd - start,
                isAbsolute = true,
                type = PumpSync.TemporaryBasalType.NORMAL,
                pumpId = start,
                pumpType = PumpType.DIACONN_G8,
                pumpSerial = serial
            )
        } else if (!pumpRuns && recorded != null) {
            aapsLogger.debug(LTag.PUMP, "AAPS has a temp basal the pump does not run, ending it now")
            pumpSync.syncStopTemporaryBasalWithPumpId(timestamp = now, endPumpId = now, pumpType = PumpType.DIACONN_G8, pumpSerial = serial)
        }
    }

    /**
     * The temp basal of [logStart] recorded with the values and the pump id the history read gave it. The type is left
     * as AAPS has it. True when AAPS has a temp basal now: it refuses one that another record followed.
     */
    private suspend fun recordAgain(pumpSync: PumpSync, aapsLogger: AAPSLogger, logStart: DiaconnLogStart, serial: String): Boolean {
        aapsLogger.debug(LTag.PUMP, "The pump runs the temp basal of its log record ${logStart.timestamp} that AAPS does not have, recording it again")
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = logStart.timestamp,
            rate = PumpRate(logStart.value),
            duration = logStart.duration,
            isAbsolute = true,
            type = null,
            pumpId = logStart.timestamp,
            pumpType = PumpType.DIACONN_G8,
            pumpSerial = serial
        )
        return pumpSync.expectedPumpState().temporaryBasal != null
    }
}
