package app.aaps.pump.diaconn

import app.aaps.pump.diaconn.common.RecordTypes
import app.aaps.pump.diaconn.database.DiaconnHistoryRecord
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DiaconnLogStartTest {

    private fun tempBasalStart(timestamp: Long, minutes: Int = TB_MINUTES, pumpUid: String = PUMP) =
        DiaconnHistoryRecord(timestamp = timestamp, code = RecordTypes.RECORD_TYPE_TB, value = RATE, duration = minutes, pumpUid = pumpUid)

    /** As the history read stores the stop of a temp basal: no duration. */
    private fun tempBasalStop(timestamp: Long) = DiaconnHistoryRecord(timestamp = timestamp, code = RecordTypes.RECORD_TYPE_TB, value = RATE, pumpUid = PUMP)

    private fun bolus(timestamp: Long, type: String, amount: Double, duration: Int) =
        DiaconnHistoryRecord(timestamp = timestamp, code = RecordTypes.RECORD_TYPE_BOLUS, value = amount, bolusType = type, duration = duration, pumpUid = PUMP)

    // The status counts whole minutes from the start, so its start is up to a minute after the log record.
    @Test
    fun theStartOfTheRunningTempBasalIsFound() {
        val records = listOf(tempBasalStart(LOG_START - HOUR_MS), tempBasalStop(LOG_START - HOUR_MS / 2), tempBasalStart(LOG_START))

        val found = DiaconnLogStart.tempBasal(records, PUMP, STATUS_START, TB_MS)

        assertThat(found).isEqualTo(DiaconnLogStart(LOG_START, RATE, TB_MS))
    }

    // The newest start is the running temp basal. One that was not read yet is not taken for an older one.
    @Test
    fun anOlderTempBasalIsNotTakenForTheRunningOne() {
        val found = DiaconnLogStart.tempBasal(listOf(tempBasalStart(LOG_START - HOUR_MS)), PUMP, STATUS_START, TB_MS)

        assertThat(found).isNull()
    }

    @Test
    fun aTempBasalOfAnotherLengthIsNotTaken() {
        val found = DiaconnLogStart.tempBasal(listOf(tempBasalStart(LOG_START, minutes = 2 * TB_MINUTES)), PUMP, STATUS_START, TB_MS)

        assertThat(found).isNull()
    }

    @Test
    fun aTempBasalOfAnotherPumpIsNotTaken() {
        val found = DiaconnLogStart.tempBasal(listOf(tempBasalStart(LOG_START, pumpUid = "other")), PUMP, STATUS_START, TB_MS)

        assertThat(found).isNull()
    }

    // A square bolus start keeps its length in steps of 10 minutes; its end record has the amount given.
    @Test
    fun theStartOfASquareBolusIsFound() {
        val records = listOf(bolus(LOG_START, DiaconnLogStart.SQUARE, EB_AMOUNT, EB_MINUTES / 10), bolus(LOG_START + 1_000, DiaconnLogStart.SQUARE, 0.4, EB_MINUTES / 10))

        val found = DiaconnLogStart.extendedBolus(records, PUMP, STATUS_START, EB_MS, EB_AMOUNT)

        assertThat(found).isEqualTo(DiaconnLogStart(LOG_START, EB_AMOUNT, EB_MS))
    }

    // The start of a dual bolus keeps its length in minutes.
    @Test
    fun theStartOfADualBolusIsFound() {
        val found = DiaconnLogStart.extendedBolus(listOf(bolus(LOG_START, DiaconnLogStart.DUAL, EB_AMOUNT, EB_MINUTES)), PUMP, STATUS_START, EB_MS, EB_AMOUNT)

        assertThat(found).isEqualTo(DiaconnLogStart(LOG_START, EB_AMOUNT, EB_MS))
    }

    @Test
    fun aNormalBolusIsNotAnExtendedBolus() {
        val found = DiaconnLogStart.extendedBolus(listOf(bolus(LOG_START, "B", EB_AMOUNT, EB_MINUTES / 10)), PUMP, STATUS_START, EB_MS, EB_AMOUNT)

        assertThat(found).isNull()
    }

    private companion object {

        const val PUMP = "pump"
        const val RATE = 1.0
        const val TB_MINUTES = 30
        const val TB_MS = TB_MINUTES * 60_000L
        const val EB_AMOUNT = 1.5
        const val EB_MINUTES = 30
        const val EB_MS = EB_MINUTES * 60_000L
        const val HOUR_MS = 3_600_000L
        const val LOG_START = 1_794_419_550_000L
        const val STATUS_START = LOG_START + 40_000L
    }
}
