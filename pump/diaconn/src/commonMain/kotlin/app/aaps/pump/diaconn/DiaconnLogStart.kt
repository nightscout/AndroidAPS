package app.aaps.pump.diaconn

import app.aaps.pump.diaconn.common.RecordTypes
import app.aaps.pump.diaconn.database.DiaconnHistoryRecord
import kotlin.math.abs

/**
 * The start record of a temp basal or an extended bolus that the pump runs, as the history read stored it. Its time is
 * the pump id of the record in AAPS, and [value] and [duration] are what the history read stored in AAPS.
 *
 * The status gives a start only in whole minutes, counted back from the read, so a record made from the status has
 * another pump id. When the same pump is paired again, AAPS puts back what the unpair ended only for the same pump id.
 * With another one it counted the temp basal of a real G8 from the new pairing only, while the pump ran it all the time
 * (2026-12-11). The history read does not give the start again: the driver keeps the pump log it has read.
 */
data class DiaconnLogStart(val timestamp: Long, val value: Double, val duration: Long) {

    companion object {

        /** The status counts the time from the start in whole minutes, so its start is up to a minute late. */
        private const val MATCH_MS = 2 * 60_000L
        private const val MINUTE_MS = 60_000L
        private const val TEN_MINUTES = 10

        /** Half of the 0.01 U step of the pump. */
        private const val AMOUNT_MATCH = 0.005

        /** A square bolus in the log ([DiaconnHistoryRecord.bolusType]). */
        const val SQUARE = "E"

        /** A dual bolus in the log: its square part is an extended bolus in AAPS. */
        const val DUAL = "D"

        /** The records [tempBasal] and [extendedBolus] need: from a little before [statusStart] on. */
        fun searchFrom(statusStart: Long): Long = statusStart - MATCH_MS

        /**
         * The newest temp basal start of the pump [pumpUid], when it is the temp basal the status says runs from
         * [statusStart] for [duration] ms. A start record has a duration, a stop record has none.
         */
        fun tempBasal(records: List<DiaconnHistoryRecord>, pumpUid: String, statusStart: Long, duration: Long): DiaconnLogStart? =
            records.filter { it.pumpUid == pumpUid && it.code == RecordTypes.RECORD_TYPE_TB && it.duration > 0 && it.timestamp <= statusStart + MATCH_MS }
                .maxByOrNull { it.timestamp }
                ?.takeIf { it.timestamp >= statusStart - MATCH_MS && it.duration * MINUTE_MS == duration }
                ?.let { DiaconnLogStart(it.timestamp, it.value, duration) }

        /**
         * The start of the extended bolus of [amount] U over [duration] ms that the status says runs from [statusStart].
         * The start of a square bolus keeps its length in steps of 10 minutes, the start of a dual bolus in minutes.
         */
        fun extendedBolus(records: List<DiaconnHistoryRecord>, pumpUid: String, statusStart: Long, duration: Long, amount: Double): DiaconnLogStart? =
            records.filter { it.pumpUid == pumpUid && it.code == RecordTypes.RECORD_TYPE_BOLUS && abs(it.timestamp - statusStart) <= MATCH_MS && abs(it.value - amount) < AMOUNT_MATCH }
                .filter { it.bolusType == SQUARE && it.duration * TEN_MINUTES * MINUTE_MS == duration || it.bolusType == DUAL && it.duration * MINUTE_MS == duration }
                .maxByOrNull { it.timestamp }
                ?.let { DiaconnLogStart(it.timestamp, it.value, duration) }
    }
}
