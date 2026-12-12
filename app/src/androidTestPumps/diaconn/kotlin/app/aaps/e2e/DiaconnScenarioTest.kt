package app.aaps.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.diaconn.alerts.DiaconnAlertKind
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorPeripheral
import app.aaps.pump.diaconn.emulator.DiaconnPumpEmulator
import app.aaps.pump.diaconn.emulator.DiaconnPumpState
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The Diaconn G8 driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. The tests
 * here are for what only the G8 does.
 */
@RunWith(AndroidJUnit4::class)
class DiaconnScenarioTest : AbstractPumpScenarioTest() {

    override fun pumpUnderTest(): PumpUnderTest = DiaconnPumpUnderTest()

    private val pumpState: DiaconnPumpState get() = (scenario.control as DiaconnEmulatorPeripheral).pumpState

    private val emulator: DiaconnPumpEmulator get() = (scenario.control as DiaconnEmulatorPeripheral).pumpSide.emulator

    @Ignore("The report a real G8 sends for an empty reservoir was never seen, so the emulator does not send one")
    @Test
    override fun anEmptyReservoirRaisesAnAlarm() {
    }

    /**
     * Low insulin and a low battery while the pump still gives insulin: each is a warning of its own kind, not a
     * critical alarm as an occlusion is. The emulator sends both as grade 2 with process 1 (UNVERIFIED on a real G8).
     */
    @Test
    fun lowInsulinAndALowBatteryAreWarnings() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("the pump reports low insulin").that(scenario.control.raise(EmulatedAlarm.LOW_RESERVOIR)).isTrue()
        assertWithMessage("the pump reports a low battery").that(scenario.control.raise(EmulatedAlarm.LOW_BATTERY)).isTrue()
        // AAPS learns of them at the latest at its next connection to the pump.
        scenario.readStatusOnNewLink()
        scenario.checkAlarm(DiaconnAlertKind.INSULIN_LACK)
        scenario.checkAlarm(DiaconnAlertKind.BATTERY)
        val severities = testGraphs.alerts.active.value.filter { it.source == DiaconnAlertKind.SOURCE }.associate { it.kind to it.severity }
        assertWithMessage("the alerts of the pump").that(severities).containsExactly(
            DiaconnAlertKind.INSULIN_LACK, AlertSeverity.WARNING,
            DiaconnAlertKind.BATTERY, AlertSeverity.WARNING
        )
        // A notification would stay into the next test.
        testGraphs.uiInteraction.stopAlarm("scenario end")
    }

    /**
     * The pump numbers its log 0..9999 and then starts again with a higher wrap count. AAPS records a bolus only from
     * the pump log, and the driver read the old wrap to its end and then nothing more: every bolus after it was lost.
     */
    @Test
    fun bolusesAfterThePumpLogWrapsAreRecorded() {
        scenario.bringUp()
        pumpState.nextLogNumber = LOG_NEAR_ITS_END
        scenario.pair()
        repeat(BOLUSES) {
            assertWithMessage("bolus ${it + 1}").that(scenario.bolus(BOLUS).success).isTrue()
        }
        assertWithMessage("the pump log wrapped").that(pumpState.wrappingCount).isGreaterThan(0)
        scenario.readStatus()
        scenario.checkBolusRecords()
    }

    /**
     * The G8 runs a temp basal in whole 30-minute steps (its log holds 2..96 quarters of an hour). A 15-minute one was
     * sent as 30 minutes and a 45-minute one as 60, but stored as asked: AAPS counted the base rate while the pump still
     * gave the temp basal.
     */
    @Test
    fun aTempBasalIsStoredAsLongAsThePumpRunsIt() {
        scenario.bringUp()
        scenario.pair()
        for (minutes in listOf(SHORT_MINUTES, ODD_MINUTES)) {
            assertWithMessage("temp basal of $minutes min").that(scenario.tempBasal(RATE, minutes).success).isTrue()
            // The driver records a temp basal from the pump log, which a status read reads.
            scenario.readStatus()
            val stored = checkNotNull(runBlocking { testGraphs.persistenceLayer.getTemporaryBasalActiveAt(System.currentTimeMillis()) }) {
                "AAPS has no temp basal after one of $minutes min"
            }
            val onPump = pumpState.tempBasalTime * QUARTER_HOUR_MS
            assertWithMessage("asked $minutes min: AAPS stores ${stored.duration / MINUTE_MS} min, the pump runs ${onPump / MINUTE_MS} min")
                .that(stored.duration).isEqualTo(onPump)
        }
        scenario.checkTempBasal()
    }

    /**
     * R15 on the emulator (D9, D10): the same pump unpaired right after a status read, while the queue still holds its
     * link and a temp basal runs, then paired again. A real G8 stayed connected after such an unpair, so the wizard did
     * not find it, and after the new pairing AAPS had no temp basal from the unpair to the next status read, while the
     * pump ran it all the time (2026-12-11).
     */
    @Test
    fun theSamePumpUnpairedRightAfterAReadIsFoundAgainAndKeepsItsTempBasal() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(RATE, TEMP_BASAL_MINUTES).success).isTrue()
        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()
        assertWithMessage("the queue still holds the link").that(scenario.control.state().linkUp).isTrue()

        scenario.unpair()
        val unpaired = System.currentTimeMillis()
        scenario.checkLinkClosed()
        SystemClock.sleep(PAIRED_AGAIN_AFTER_MS)
        scenario.pair()
        assertWithMessage("status read after the new pairing").that(scenario.readStatus().success).isTrue()

        scenario.checkTempBasal()
        val betweenThePairings = runBlocking { testGraphs.persistenceLayer.getTemporaryBasalActiveAt(unpaired + PAIRED_AGAIN_AFTER_MS / 2) }
        assertWithMessage("AAPS counts the temp basal between the unpair and the new pairing").that(betweenThePairings).isNotNull()
    }

    /**
     * A history read with new records reports success. The pump answers a log page with a number of its own, not the
     * number of the request, so the answer woke no request: each page waited its whole 2 s and counted as lost, and
     * the read failed while it had stored every record.
     */
    @Test
    fun aHistoryReadWithNewRecordsSucceeds() {
        scenario.bringUp()
        scenario.pair()
        // Records the driver has not read yet.
        assertWithMessage("bolus on the pump").that(scenario.control.bolusOnPump(BOLUS)).isTrue()

        assertWithMessage("history read").that(scenario.readTdds().success).isTrue()
    }

    /**
     * A profile write is taken at the first try. A real G8 refuses the start of a written basal for a while after the
     * write, also right after its basal setting report (2026-11-12): a driver that started it on that report had every
     * write fail, and the pump ran the new rates while AAPS kept the old profile.
     */
    @Test
    fun aProfileWriteIsTakenAtTheFirstTry() {
        scenario.bringUp()
        scenario.pair()

        assertWithMessage("the write of the profile").that(scenario.profileWrittenOnce(PROFILE_PERCENT)).isTrue()
    }

    /**
     * After a battery change a real G8 (2026-12-09) stopped its temp basal, and its clock answered 2117, so its records
     * had times 2^32 s earlier, in 1981. Read as local time of the phone, AAPS dropped them: a bolus given then was lost.
     * The records written on that clock get their times from it, and the clock is set with no alarm.
     */
    @Test
    fun aBatteryChangeKeepsTheTimesOfTheHistory() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(RATE, HOUR_MINUTES).success).isTrue()
        scenario.readStatus()

        emulator.replaceBattery()
        scenario.awaitTrue("the pump stops its temp basal after the reset") { !pumpState.tempBasalRunning }
        val givenAt = System.currentTimeMillis()
        assertWithMessage("bolus on the pump").that(scenario.control.bolusOnPump(BOLUS)).isTrue()
        scenario.readStatusOnNewLink()

        scenario.checkBolusRecords()
        scenario.checkNewestBolusNear(givenAt)
        scenario.checkTempBasal()
        scenario.checkNoAlarm(DiaconnAlertKind.TIME_DIFFERENCE)
        assertWithMessage("the pump clock is set, ${pumpState.clockOffsetMs} ms off").that(abs(pumpState.clockOffsetMs)).isLessThan(CLOCK_SET_MS)
    }

    /**
     * A real G8 refuses a clock setting while a temp basal runs (2026-12-09), and after a change of summer time the loop
     * runs one almost all the time: the clock stayed an hour off. The driver stops the temp basal, sets the clock and
     * starts the temp basal again.
     */
    @Test
    fun theClockIsSetWhileATempBasalRuns() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(RATE, HOUR_MINUTES).success).isTrue()
        scenario.readStatus()

        // As after the end of summer time: the phone goes back an hour, the pump does not.
        assertWithMessage("the pump clock moves").that(scenario.control.shiftPumpClock(HOUR_MS)).isTrue()
        scenario.readStatusOnNewLink()

        assertWithMessage("the pump clock is set, ${pumpState.clockOffsetMs} ms off").that(abs(pumpState.clockOffsetMs)).isLessThan(CLOCK_SET_MS)
        assertWithMessage("the pump runs the temp basal again").that(pumpState.tempBasalRunning).isTrue()
        scenario.checkTempBasal()
    }

    /**
     * A real G8 refuses a clock setting while an extended bolus runs (2026-12-09), which can be for hours. Until the clock
     * is set, the history gets its times from the clock that is off, also when it is read after a bolus.
     */
    @Test
    fun aBolusWhileThePumpRefusesTheClockSettingIsStoredAtItsTime() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("extended bolus").that(scenario.extendedBolus(EXTENDED_UNITS, HOUR_MINUTES).success).isTrue()
        scenario.readStatus()
        assertWithMessage("the pump clock moves").that(scenario.control.shiftPumpClock(-HOUR_MS)).isTrue()
        scenario.readStatusOnNewLink()
        assertWithMessage("the pump refused the clock setting").that(abs(pumpState.clockOffsetMs)).isGreaterThan(CLOCK_SET_MS)

        val givenAt = System.currentTimeMillis()
        assertWithMessage("bolus").that(scenario.bolus(BOLUS).success).isTrue()

        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkNewestBolusNear(givenAt)
        scenario.checkExtendedBolus()
    }

    private companion object {

        const val PROFILE_PERCENT = 110

        /** Five records before the end of the log, so a few boluses wrap it. */
        const val LOG_NEAR_ITS_END = 9995
        const val BOLUSES = 7
        const val BOLUS = 0.5

        /** Above the base rate of the test profile: a temp basal at the base rate is no temp basal. */
        const val RATE = 1.0
        const val SHORT_MINUTES = 15
        const val ODD_MINUTES = 45
        const val TEMP_BASAL_MINUTES = 30

        /**
         * As a real user, who takes minutes to pair again: AAPS takes the last minute before a registration as the new
         * pump's anyway, so a shorter time would not test the gap.
         */
        const val PAIRED_AGAIN_AFTER_MS = 70_000L
        const val MINUTE_MS = 60_000L
        const val QUARTER_HOUR_MS = 15 * MINUTE_MS
        const val HOUR_MINUTES = 60
        const val HOUR_MS = 60 * MINUTE_MS
        const val EXTENDED_UNITS = 1.0

        /** A clock AAPS set is off by about the time of one message. */
        const val CLOCK_SET_MS = 10_000L
    }
}
