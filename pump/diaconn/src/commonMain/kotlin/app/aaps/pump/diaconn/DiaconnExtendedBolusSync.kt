package app.aaps.pump.diaconn

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync

/**
 * After a status read, AAPS must not count an extended bolus that the Diaconn G8 does not run.
 *
 * The pump may stop one and write no stop record to its log: UNVERIFIED when. A battery change is not such a case: a real
 * G8 (fw 2.50, 2026-12-09) went on with its extended bolus after 30 s without its battery. When the same pump is paired
 * again, its history read puts back an extended bolus that only the pump change ended (`PumpSync.connectNewPump`), and
 * AAPS would count insulin for it that the pump does not give.
 */
object DiaconnExtendedBolusSync {

    /**
     * Ends at [now] the extended bolus AAPS has when the pump does not run one. Call it only while the pump gives
     * insulin: whether a G8 goes on with an extended bolus after a stop on the pump was not seen, and the next read after
     * the stop still ends one that it did not go on with.
     *
     * @param pumpRuns the status read at [now] says the pump runs an extended bolus
     */
    suspend fun followStatus(pumpSync: PumpSync, aapsLogger: AAPSLogger, pumpRuns: Boolean, now: Long, serial: String) {
        if (pumpRuns || pumpSync.expectedPumpState().extendedBolus == null) return
        aapsLogger.debug(LTag.PUMP, "AAPS has an extended bolus the pump does not run, ending it now")
        pumpSync.syncStopExtendedBolusWithPumpId(timestamp = now, endPumpId = now, pumpType = PumpType.DIACONN_G8, pumpSerial = serial)
    }
}
