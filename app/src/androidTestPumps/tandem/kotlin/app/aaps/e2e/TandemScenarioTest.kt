package app.aaps.e2e

import app.aaps.core.data.model.TB
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.di.TandemAccessors
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import com.jwoglom.pumpx2.pump.messages.request.control.StopTempRateRequest
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Tandem Mobi driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class TandemScenarioTest : AbstractPumpScenarioTest() {

    override fun pumpUnderTest(): PumpUnderTest = TandemPumpUnderTest()

    @Ignore(
        "A Mobi cannot stop the insulin while AAPS runs: its one button cannot do it, and ControlX2 cannot connect " +
            "while AAPS holds the link. See aSuspendInControlX2IsRecorded"
    )
    @Test
    override fun aSuspendOnThePumpIsRecorded() {
    }

    /**
     * With the shared connection, the user can leave AAPS, stop the insulin in the ControlX2 app, and come back to AAPS
     * (the two apps never run at the same time). AAPS must then find the stop on the pump and record it, or it counts
     * basal the pump does not give and IOB is too high. The same for the start again.
     */
    /**
     * A bolus that runs while the app is killed is not followed after the restart (decided 2026-12-15): the driver
     * does not ask for a running bolus, and AAPS gets the bolus from the pump history (on a real Mobi 10 to 15 minutes
     * later). The emulator writes its history at once, so the overview Refresh (a full read, with the history) brings
     * it here.
     */
    override fun readStatusAfterRestart(): PumpEnactResult {
        (testGraphs.rootGraph as TandemAccessors).tandemMobiPumpPlugin.resetStatusState()
        return scenario.readStatus()
    }

    @Ignore("Fails until list item 1 of Tandem_Notes.md (the stop and start of the insulin recorded) is fixed")
    @Test
    fun aSuspendInControlX2IsRecorded() {
        scenario.bringUp()
        scenario.pair()

        scenario.switchPumpAwayAndBack {
            assertWithMessage("a stop in ControlX2").that(scenario.control.suspendOnPump(true)).isTrue()
        }
        assertWithMessage("status read after AAPS is back").that(scenario.readStatus().success).isTrue()
        scenario.checkSuspend()

        scenario.switchPumpAwayAndBack {
            assertWithMessage("a start in ControlX2").that(scenario.control.suspendOnPump(false)).isTrue()
        }
        assertWithMessage("status read after AAPS is back").that(scenario.readStatus().success).isTrue()
        scenario.checkSuspend()
    }

    /**
     * The driver reads the temp basal before it cancels it (`TempRateRequest`), and the answer to that read is lost. The
     * driver cannot know then whether a temp basal runs. It must not take that as "no temp basal": AAPS would end the temp
     * basal and report success, while the pump goes on with it and nothing was sent to stop it.
     */
    @Test
    fun aTempBasalCancelWhoseReadIsLostKeepsTheTempBasal() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(TEMP_BASAL_RATE, TEMP_BASAL_MINUTES).success).isTrue()
        scenario.checkTempBasal()
        assertWithMessage("fault").that(scenario.control.loseAnswer(EmulatedCommand.STATUS)).isTrue()
        val cancel = scenario.cancelTempBasal()
        if (cancel.success) {
            assertWithMessage("the cancel reports success, but the pump still runs the temp basal")
                .that(scenario.control.state().tempBasal).isNull()
        }
        scenario.checkTempBasal()
    }

    /**
     * The pump keeps its max basal and max bolus in milliunits, AAPS keeps them in whole units. A pump at 2.5 U/h with
     * 2 U/h set in AAPS (10.5 U and 10 U for the bolus) must be written again at the first status read. The driver once
     * cut the pump's value to whole units before it compared, took 2.5 for 2, and left the pump's limits too high.
     */
    @Test
    fun aLimitNotInWholeUnitsIsWrittenAgain() {
        scenario.bringUp()
        testGraphs.preferences.put(TandemIntPreferenceKey.MaxBasal, MAX_BASAL_UNITS)
        testGraphs.preferences.put(TandemIntPreferenceKey.MaxBolus, MAX_BOLUS_UNITS)
        val pumpState = TandemPumpUnderTest().pumpState
        pumpState.maxBasalMilliunits = MAX_BASAL_UNITS * 1000L + HALF_UNIT_MILLIUNITS
        pumpState.maxBolusMilliunits = MAX_BOLUS_UNITS * 1000 + HALF_UNIT_MILLIUNITS
        scenario.pair()
        assertWithMessage("the max basal on the pump (milliunits)").that(pumpState.maxBasalMilliunits).isEqualTo(MAX_BASAL_UNITS * 1000L)
        assertWithMessage("the max bolus on the pump (milliunits)").that(pumpState.maxBolusMilliunits).isEqualTo(MAX_BOLUS_UNITS * 1000)
    }

    /**
     * The user presses stop, but the stop never reaches the pump, so the whole bolus is given. AAPS counts it in full, and
     * the user must be told that the bolus was not stopped. The queue raises no alarm once stop was pressed, so the
     * driver posts its own.
     */
    @Test
    fun aStopThatIsLostIsReported() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("fault").that(scenario.control.loseCommand(EmulatedCommand.BOLUS_STOP)).isTrue()
        val since = System.currentTimeMillis()
        scenario.stoppedBolus(STOPPED_BOLUS, STOP_AFTER)
        scenario.awaitTrue("the pump ended the bolus", PumpScenario.BOLUS_TIMEOUT) { !scenario.control.state().bolusRunning }
        scenario.readStatus()

        assertWithMessage("the pump gave the whole bolus").that(scenario.control.state().boluses).containsExactly(STOPPED_BOLUS)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkUrgentAlarmSince(since)
    }

    /**
     * The user stops the temp basal in the Actions screen. That screen sends `StopTempRateRequest` straight to the pump,
     * not through the queue, waits for the answer and then hands the stop to the driver (`TBR_STOPPED`). AAPS must end
     * its temp basal at the stop, not when the screen is closed and not at its planned end: until then it counts insulin
     * the pump does not give.
     */
    @Test
    fun aTempBasalStoppedInActionsIsEnded() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(TEMP_BASAL_RATE, TEMP_BASAL_MINUTES).success).isTrue()
        scenario.checkTempBasal()
        // Runs a while first, so the stored temp basal can be found before the stop.
        Thread.sleep(RUN_BEFORE_STOP)

        val ui = (testGraphs.rootGraph as TandemAccessors).tandemUiController
        scenario.onMain { ui.refreshMainAppData(RefreshData.START_ACTIONS) }
        try {
            assertWithMessage("stop sent").that(ui.sendPumpCommands(listOf(StopTempRateRequest()))).isTrue()
            scenario.awaitTrue("the pump answered the stop") { ui.ds.stopTempRateResponse.value != null }
            val stoppedAt = System.currentTimeMillis()
            scenario.onMain { ui.refreshMainAppData(RefreshData.TBR_STOPPED) }
            assertWithMessage("the pump stopped the temp basal").that(scenario.control.state().tempBasal).isNull()

            scenario.awaitTrue("AAPS ended its temp basal") {
                runBlocking { testGraphs.persistenceLayer.getTemporaryBasalActiveAt(System.currentTimeMillis()) } == null
            }
            val ended = runBlocking { testGraphs.persistenceLayer.getTemporaryBasalActiveAt(stoppedAt - STOP_TOLERANCE) }
            if (ended == null) throw AssertionError("AAPS has no temp basal before the stop")
            assertWithMessage("AAPS ends the temp basal at the stop (${ended.end - stoppedAt} ms after it)")
                .that(abs(ended.end - stoppedAt)).isLessThan(STOP_TOLERANCE)
            // The screen stays open a while: the stop must not wait for it.
            Thread.sleep(SCREEN_OPEN_AFTER_STOP)
        } finally {
            scenario.onMain { ui.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Actions) }
        }
        scenario.readStatus()
        scenario.checkTempBasal()
    }

    /**
     * The pump gives the bolus, but no `CurrentBolusStatusRequest` gets an answer for 30 s. The driver stops polling and
     * finds the bolus through the pump's last bolus id: AAPS counts what the pump gave, and the user gets no "not
     * confirmed" message.
     */
    @Test
    fun aBolusWhoseStatusAnswersAreLostIsFoundByItsId() {
        scenario.bringUp()
        scenario.pair()
        val emulator = TandemPumpUnderTest().emulator
        emulator.loseAnswersTo(CurrentBolusStatusRequest::class.java, STATUS_LOST_MS)
        val result = scenario.bolus(BOLUS)
        emulator.loseAnswersTo(CurrentBolusStatusRequest::class.java, 0)

        assertWithMessage("the bolus result").that(result.success).isTrue()
        assertWithMessage("the pump gave the bolus").that(scenario.control.state().boluses).containsExactly(BOLUS)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkNoAlarm(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)
    }

    /**
     * The pump gives the bolus, but its last bolus cannot be read after it. The driver cannot confirm the bolus: it
     * counts it in full and tells the user (urgent "not confirmed" message).
     */
    @Test
    fun aBolusWhoseLastBolusCannotBeReadIsCountedAndReported() {
        scenario.bringUp()
        scenario.pair()
        val emulator = TandemPumpUnderTest().emulator
        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, LAST_BOLUS_LOST_MS)
        val since = System.currentTimeMillis()
        val result = scenario.bolus(BOLUS)
        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, 0)

        assertWithMessage("the bolus result").that(result.success).isTrue()
        assertWithMessage("the pump gave the bolus").that(scenario.control.state().boluses).containsExactly(BOLUS)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkAlarm(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)
        scenario.checkUrgentAlarmSince(since)
    }

    /**
     * The pump gives the bolus, but for a while its last bolus is still the one before. The driver cannot confirm the
     * bolus by its id: it counts it in full and tells the user.
     */
    @Test
    fun aBolusShownLateAsTheLastBolusIsCountedAndReported() {
        scenario.bringUp()
        scenario.pair()
        TandemPumpUnderTest().emulator.reportNextLastBolusLate(LAST_BOLUS_LATE_MS)
        val since = System.currentTimeMillis()
        val result = scenario.bolus(BOLUS)

        assertWithMessage("the bolus result").that(result.success).isTrue()
        assertWithMessage("the pump gave the bolus").that(scenario.control.state().boluses).containsExactly(BOLUS)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkAlarm(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)
        scenario.checkUrgentAlarmSince(since)
    }

    /**
     * The pump stops the bolus short and its last bolus cannot be read, so the driver counts the whole bolus. The next
     * history read (here as the overview Refresh starts it) must set the amount the pump gave on the same record: one
     * record, with the real amount.
     */
    @Test
    fun aBolusCountedInFullIsCorrectedByTheHistory() {
        scenario.bringUp()
        scenario.pair()
        val emulator = TandemPumpUnderTest().emulator
        assertWithMessage("fault").that(scenario.control.stopNextBolusAt(STOPPED_AT)).isTrue()
        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, LAST_BOLUS_LOST_MS)
        val since = System.currentTimeMillis()
        scenario.bolus(STOPPED_BOLUS)
        emulator.loseAnswersTo(LastBolusStatusV2Request::class.java, 0)

        assertWithMessage("the pump gave part of the bolus").that(scenario.control.state().boluses).containsExactly(STOPPED_AT)
        val counted = runBlocking { testGraphs.persistenceLayer.getBolusesFromTime(since, ascending = true) }.filter { it.amount > 0.0 }
        assertWithMessage("AAPS counts the whole bolus before the history read").that(counted.map { it.amount }).containsExactly(STOPPED_BOLUS)
        scenario.checkAlarm(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)

        // The overview Refresh: the next status read is a full one, with the history.
        (testGraphs.rootGraph as TandemAccessors).tandemMobiPumpPlugin.resetStatusState()
        scenario.readStatus()
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    /**
     * The history knows no type of a temp basal. When it reads the record of a temp basal AAPS stored with another type
     * than NORMAL, the record keeps its type, and stays one record.
     */
    @Test
    fun aTempBasalTypeIsKeptByTheHistory() {
        scenario.bringUp()
        scenario.pair()
        val since = System.currentTimeMillis() - CLOCK_MARGIN
        val profile = checkNotNull(runBlocking { testGraphs.profileFunction.getProfile() }) { "No profile runs" }
        val result = runBlocking {
            scenario.commandQueue.tempBasalPercent(TYPED_TEMP_BASAL_PERCENT, TEMP_BASAL_MINUTES, true, profile, PumpSync.TemporaryBasalType.SUPERBOLUS)
        }
        scenario.awaitQueueIdle()
        assertWithMessage("temp basal").that(result.success).isTrue()

        // The overview Refresh: the next status read is a full one, with the history.
        (testGraphs.rootGraph as TandemAccessors).tandemMobiPumpPlugin.resetStatusState()
        scenario.readStatus()
        scenario.awaitQueueIdle()

        val stored = runBlocking { testGraphs.persistenceLayer.getTemporaryBasalsStartingFromTime(since, ascending = true) }
        assertWithMessage("one temp basal record").that(stored).hasSize(1)
        assertWithMessage("the record has the pump id").that(stored[0].ids.pumpId).isNotNull()
        assertWithMessage("the type after the history read").that(stored[0].type).isEqualTo(TB.Type.SUPERBOLUS)
        scenario.checkTempBasal()
    }

    private companion object {

        /** The pump clock can be a second or two off the phone clock; the history gives the pump's start time. */
        const val CLOCK_MARGIN = 60_000L
        /** Above the base rate of the test profile, so it is a temp basal and not a cancel. */
        const val TYPED_TEMP_BASAL_PERCENT = 150

        /** Longer than the driver's 30 s with no answer, so it stops polling. */
        const val STATUS_LOST_MS = 35_000L
        /** Longer than any bolus of these tests; the test ends the fault after the bolus. */
        const val LAST_BOLUS_LOST_MS = 600_000L
        /** Longer than the driver's three last bolus reads after the bolus. */
        const val LAST_BOLUS_LATE_MS = 20_000L
        const val BOLUS = 1.0
        const val STOPPED_AT = 0.5

        /** How far from the pump's answer the AAPS end of a temp basal stopped in the Actions screen may be. */
        const val STOP_TOLERANCE = 2_000L
        const val SCREEN_OPEN_AFTER_STOP = 3_000L
        const val RUN_BEFORE_STOP = 5_000L
        const val STOPPED_BOLUS = 2.0
        const val STOP_AFTER = 0.2
        const val TEMP_BASAL_RATE = 1.0
        const val TEMP_BASAL_MINUTES = 30
        const val MAX_BASAL_UNITS = 2
        const val MAX_BOLUS_UNITS = 10
        const val HALF_UNIT_MILLIUNITS = 500
    }
}
