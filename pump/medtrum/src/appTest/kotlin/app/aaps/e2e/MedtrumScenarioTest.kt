package app.aaps.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.alerts.MedtrumAlertKind
import app.aaps.pump.medtrum.di.MedtrumAccessors
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import app.aaps.pump.medtrum.emulator.MedtrumPumpEmulator
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Medtrum driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class MedtrumScenarioTest : AbstractPumpScenarioTest() {

    private val medtrum = MedtrumPumpUnderTest()

    override fun pumpUnderTest(): PumpUnderTest = medtrum

    @Ignore("The user stops the patch before the unpair, so the same patch is never paired again")
    @Test
    override fun aPumpPairedAgainKeepsWhatItRuns() {
    }

    @Ignore("A Medtrum patch has no buttons: it gives a bolus only from the app")
    @Test
    override fun aBolusGivenOnThePumpIsImported() {
    }

    @Ignore("A Medtrum patch has no buttons: it stops the insulin only from the app, or at a maximum")
    @Test
    override fun aSuspendOnThePumpIsRecorded() {
    }

    /** The patch behind the emulated base, for what only a Medtrum patch does. */
    private val patch: MedtrumPumpEmulator get() = (scenario.control as MedtrumEmulatorPeripheral).pumpSide.emulator

    private val driver: MedtrumPump get() = (testGraphs.rootGraph as MedtrumAccessors).medtrumPump

    /**
     * The patch started and says that it is active, but its answer to the activation is lost (#5829). AAPS must know the
     * new patch then: its id, its profile, and what it gives.
     */
    @Test
    fun anActivationWhoseAnswerIsLostIsKnown() {
        scenario.bringUp()
        medtrum.beforeActivation = { patch.loseActivationAnswer() }
        scenario.pair()
        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()

        assertWithMessage("the id of the patch").that(driver.patchId).isEqualTo(patch.state.patchId.toLong())
        assertWithMessage("bolus").that(scenario.bolus(BOLUS).success).isTrue()
        scenario.checkBolusRecords()
        scenario.checkStatusShown()
    }

    /** The patch cannot be reached when the user activates it. The same patch is activated later, and nothing is counted twice. */
    @Test
    fun anActivationThatFailedIsTriedAgain() {
        scenario.bringUp()
        medtrum.firstActivationFails = true
        val before = patch.state.patchId
        scenario.pair()

        assertWithMessage("the same patch").that(patch.state.patchId).isEqualTo(before)
        assertWithMessage("the id of the patch").that(driver.patchId).isEqualTo(before.toLong())
        assertWithMessage("bolus").that(scenario.bolus(BOLUS).success).isTrue()
        scenario.checkBolusRecords()
        scenario.checkStatusShown()
    }

    /**
     * "Unpair" on the overview does not ask for a stopped patch. AAPS counts nothing more from it, and shows nothing of it:
     * not its last bolus and not its last connection (acceptance D9).
     */
    @Test
    fun aRunningPatchWhoseBaseIsUnpairedIsForgotten() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("bolus").that(scenario.bolus(BOLUS).success).isTrue()
        assertWithMessage("temp basal").that(scenario.tempBasal(TEMP_BASAL_RATE, TEMP_BASAL_MINUTES).success).isTrue()

        medtrum.forgetBase(scenario)

        scenario.checkNothingCountedFromRemovedPump()
        scenario.checkLinkClosed()
        val pump = testGraphs.activePlugin.activePumpInternal
        assertWithMessage("last bolus").that(pump.lastBolusTime.value).isNull()
        assertWithMessage("amount of the last bolus").that(pump.lastBolusAmount.value).isNull()
        assertWithMessage("last connection").that(pump.lastDataTime.value).isEqualTo(0L)
        // The driver stores that no insulin runs, without a base. AAPS must know by then that the base is gone.
        scenario.awaitTrue("a temp basal of 0 U/h without a base") {
            val running = runBlocking { testGraphs.persistenceLayer.getTemporaryBasalActiveAt(System.currentTimeMillis()) }
            running?.rate == 0.0 && running.ids.pumpSerial == "0"
        }
        scenario.checkNoCard(NotificationId.WRONG_PUMP_DATA)
    }

    /**
     * The patch finds a fault of its own and stops for good. AAPS raises an alarm, counts no insulin more, and does not send
     * it one command after the other.
     */
    @Test
    fun aPatchFaultRaisesAnAlarmAndStopsTheInsulin() {
        scenario.bringUp()
        scenario.pair()
        scenario.checkLinkClosed()
        val since = System.currentTimeMillis()
        patch.faultPatch()
        scenario.readStatusOnNewLink()

        scenario.checkUrgentAlarmSince(since)
        scenario.checkSuspend()
        val sent = scenario.control.state().commands
        testGraphs.rxBus.send(EventProfileChangeRequested())
        scenario.awaitQueueIdle()
        scenario.checkLinkClosed()
        assertWithMessage("commands to a patch that stopped for good").that(scenario.control.state().commands - sent).isAtMost(medtrum.maxCommandsPerStatusRead)
    }

    /**
     * A patch with a low battery still gives the warning when it stops. Nothing may ring for a patch that is gone (acceptance
     * A6). Whether the driver reads that warning before or after it ended the alerts is chance here. `RealMedtrumPacketsTest`
     * tests the message by itself.
     */
    @Test
    fun aStoppedPatchHasNoAlert() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("low battery").that(scenario.control.raise(EmulatedAlarm.LOW_BATTERY)).isTrue()
        scenario.readStatusOnNewLink()
        scenario.checkAlarm(MedtrumAlertKind.BATTERY)

        medtrum.deactivate(scenario)

        scenario.checkLinkClosed()
        scenario.checkAlarmEnded(MedtrumAlertKind.BATTERY)
    }

    /** The patch stops at the daily maximum. AAPS records the stop, raises an alarm, and "Reset alarms" starts the insulin again. */
    @Test
    fun aDailyMaximumStopsThePatchUntilTheUserResetsIt() = aMaximumStopsThePatchUntilTheUserResetsIt(daily = true)

    @Test
    fun anHourlyMaximumStopsThePatchUntilTheUserResetsIt() = aMaximumStopsThePatchUntilTheUserResetsIt(daily = false)

    private fun aMaximumStopsThePatchUntilTheUserResetsIt(daily: Boolean) {
        scenario.bringUp()
        scenario.pair()
        scenario.checkLinkClosed()
        val since = System.currentTimeMillis()
        patch.reachMaximum(daily)
        scenario.readStatusOnNewLink()

        scenario.checkUrgentAlarmSince(since)
        assertWithMessage("the patch stopped").that(scenario.control.state().suspended).isTrue()
        scenario.checkSuspend()

        assertWithMessage("reset of the alarms").that(runBlocking { scenario.commandQueue.clearAlarms() }.success).isTrue()
        scenario.awaitQueueIdle()
        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()

        assertWithMessage("the patch runs again").that(scenario.control.state().suspended).isFalse()
        scenario.checkSuspend()
        scenario.checkTempBasal()
        scenario.awaitPumpRuns()
        assertWithMessage("bolus").that(scenario.bolus(BOLUS).success).isTrue()
        scenario.checkBolusRecords()
    }

    /** A stop at each moment of a bolus: at once, while the link comes up, and while the patch gives it. AAPS counts what the patch gave. */
    @Test
    fun aBolusStoppedAtAnyMomentCountsWhatThePatchGave() {
        scenario.bringUp()
        scenario.pair()
        // Before the queue has the bolus there is nothing to stop, and the user has no stop button
        STOP_DELAYS.forEach { delay -> stopBolusAt(delay, "the queue has the bolus") { scenario.commandQueue.bolusInQueue() } }
        LINK_STOP_DELAYS.forEach { delay -> stopBolusAt(delay, "the link is up") { scenario.control.state().linkUp } }
        STOP_DELAYS.forEach { delay -> stopBolusAt(delay, "the patch gives the bolus") { scenario.control.state().bolusRunning } }
    }

    /** The stop comes [delay] ms after [from]. It is no failure of the bolus: the user would hear an alarm. */
    private fun stopBolusAt(delay: Long, what: String, from: () -> Boolean) {
        scenario.checkLinkClosed()
        val answer = scenario.startBolus(STOPPED_BOLUS)
        scenario.awaitTrue(what, condition = from)
        SystemClock.sleep(delay)
        scenario.stopBolus()
        val result = scenario.await(answer)
        assertWithMessage("a bolus stopped $delay ms after $what is a success, or never left the queue").that(result.success || result.cancelled).isTrue()
        scenario.awaitQueueIdle()
        scenario.awaitTrue("the patch gives no bolus, $delay ms") { !scenario.control.state().bolusRunning }
        assertWithMessage("status read after a stop at $delay ms").that(scenario.readStatus().success).isTrue()
        assertWithMessage("a stop at $delay ms ends the bolus before its end").that(scenario.control.state().boluses.filter { it >= STOPPED_BOLUS }).isEmpty()
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    private companion object {

        const val BOLUS = 0.5
        const val STOPPED_BOLUS = 3.0
        const val TEMP_BASAL_RATE = 1.5
        const val TEMP_BASAL_MINUTES = 60

        val STOP_DELAYS = listOf(0L, 50L, 300L)
        val LINK_STOP_DELAYS = listOf(0L, 600L)
    }
}
