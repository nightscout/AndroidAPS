package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.AppScenario
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.testcategories.AppRestart
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The Omnipod Dash driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class DashScenarioTest : AbstractPumpScenarioTest() {

    private lateinit var pump: DashPumpUnderTest

    override fun pumpUnderTest(): PumpUnderTest = DashPumpUnderTest().also { pump = it }

    @Ignore("A pod has no buttons: it gives a bolus only from the app")
    @Test
    override fun aBolusGivenOnThePumpIsImported() {
    }

    @Ignore("A pod has no buttons: it stops the insulin only from the app")
    @Test
    override fun aSuspendOnThePumpIsRecorded() {
    }

    @Ignore("A pod has no clock and no history: it reports only minutes since its activation and pulses")
    @Test
    override fun aBolusWithThePumpClockOffIsStoredAtItsTime() {
    }

    @Ignore("A pod is deactivated at its unpair and stops its insulin, so the same pod is never paired again")
    @Test
    override fun aPumpPairedAgainKeepsWhatItRuns() {
    }

    /**
     * The pod gives the bolus and its answer is lost. The bolus is counted, and it is also reported as given: the
     * amount came from the record of the last bolus, which is not filled in yet when a status read confirms the command.
     */
    @Test
    fun aBolusWhoseAnswerIsLostIsReportedAsGiven() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("fault").that(scenario.control.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()

        val result = scenario.bolus(BOLUS)
        scenario.awaitTrue("the pod ended the bolus", PumpScenario.BOLUS_TIMEOUT) { !scenario.control.state().bolusRunning }
        scenario.readStatus()

        assertWithMessage("the pod gave the bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords()
        assertWithMessage("result: success=${result.success} enacted=${result.enacted} bolusDelivered=${result.bolusDelivered}")
            .that(result.success).isTrue()
    }

    /**
     * A bolus start that never reaches the pod, after an earlier bolus on the same pod. It is reported as not given:
     * the amount of the earlier bolus was taken for it.
     */
    @Test
    fun aBolusStartThatIsLostAfterABolusIsReportedAsNotGiven() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("first bolus").that(scenario.bolus(BOLUS).success).isTrue()
        scenario.checkBolusRecords()
        assertWithMessage("fault").that(scenario.control.loseCommand(EmulatedCommand.BOLUS_START)).isTrue()

        val lost = scenario.bolus(BOLUS)
        assertWithMessage("result: success=${lost.success} enacted=${lost.enacted} bolusDelivered=${lost.bolusDelivered}")
            .that(lost.success).isFalse()
        assertWithMessage("the reason for the user").that(lost.comment).isNotEmpty()
        scenario.readStatus()

        assertWithMessage("the pod gave only the first bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    /**
     * The pod takes the bolus and its answer is lost. Then the pod stops the bolus on its own, as at an occlusion, so
     * the status read that confirms the bolus is also the one that reports the fault. AAPS must count what the pod
     * gave, and must tell the user that the bolus was not given in full.
     */
    @Test
    fun aBolusWhoseAnswerIsLostAndThatThePodStopsCountsWhatItGave() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("lost answer").that(scenario.control.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()
        assertWithMessage("fault").that(scenario.control.stopNextBolusAt(POD_STOPS_AT)).isTrue()

        val wentThrough = scenario.userBolus(STOPPED_BOLUS)
        scenario.readStatus()

        val given = scenario.control.state().boluses
        assertWithMessage("the pod gave one bolus").that(given).hasSize(1)
        assertWithMessage("the pod stopped it early").that(given.single()).isLessThan(STOPPED_BOLUS)
        assertWithMessage("the pod gave a part of it").that(given.single()).isGreaterThan(0.0)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        assertWithMessage("the bolus is reported as given").that(wentThrough).isFalse()
        scenario.checkAlarm()
    }

    /**
     * The pod gives only 4 bits of the sequence number of the last programming command it took. After some status
     * reads the next command has that same number. A bolus start with that number that never reaches the pod would
     * look taken, because the status of the pod gives the number. It must be reported as not given.
     */
    @Test
    fun aBolusStartThatIsLostWithTheNumberOfTheLastCommandIsReportedAsNotGiven() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("first bolus").that(scenario.bolus(BOLUS).success).isTrue()
        scenario.checkBolusRecords()
        pump.readStatusUntilTheNextNumberIsTheLastProgrammingNumber(scenario)
        assertWithMessage("fault").that(scenario.control.loseCommand(EmulatedCommand.BOLUS_START)).isTrue()

        val lost = scenario.bolus(BOLUS)
        assertWithMessage("result: success=${lost.success} enacted=${lost.enacted} bolusDelivered=${lost.bolusDelivered}")
            .that(lost.success).isFalse()
        scenario.readStatus()

        assertWithMessage("the pod gave only the first bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    /**
     * The next command has the number of the last programming command the pod took, so the driver reads the status
     * before it. The pod then takes the bolus and its answer is lost. That status read came before the bolus and says
     * nothing about it: the bolus is counted and reported as given.
     */
    @Test
    fun aBolusWhoseAnswerIsLostWithTheNumberOfTheLastCommandIsReportedAsGiven() {
        scenario.bringUp()
        scenario.pair()
        pump.readStatusUntilTheNextNumberIsTheLastProgrammingNumber(scenario)
        assertWithMessage("fault").that(scenario.control.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()

        val result = scenario.bolus(BOLUS)
        scenario.awaitTrue("the pod ended the bolus", PumpScenario.BOLUS_TIMEOUT) { !scenario.control.state().bolusRunning }
        scenario.readStatus()

        assertWithMessage("the pod gave the bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords()
        assertWithMessage("result: success=${result.success} enacted=${result.enacted} bolusDelivered=${result.bolusDelivered}")
            .that(result.success).isTrue()
    }

    /**
     * A temp basal that is cancelled before its first pulse gives nothing: a real Dash pod (2026-12-20) counts each temp
     * basal from its command, and the basal does not make it up. AAPS counts the time at the temp basal rate, so the
     * pod falls behind by almost one pulse each time. The driver must make that up with basal corrections of one pulse,
     * and must not give more than the pod fell behind.
     *
     * Takes some minutes: the pod gives its pulses by the phone's clock.
     */
    @Test
    fun aTempBasalCancelledBeforeItsFirstPulseIsMadeUpByBasalCorrections() {
        scenario.bringUp()
        scenario.pair()
        val before = scenario.control.state().boluses.size

        repeat(CYCLES) {
            assertWithMessage("temp basal").that(scenario.tempBasal(CORRECTION_TEMP_BASAL_RATE, 30).success).isTrue()
            val rate = checkNotNull(scenario.control.state().tempBasal?.absolute) { "No temp basal on the pod" }
            // One pulse of 0.05 U at this rate takes this long. Cancel a little before it.
            val pulseMs = (PULSE_UNITS / rate * HOUR_MS).toLong()
            Thread.sleep(pulseMs - CANCEL_BEFORE_PULSE_MS)
            assertWithMessage("cancel").that(scenario.cancelTempBasal().success).isTrue()
        }
        scenario.awaitTrue("a basal correction", CORRECTION_TIMEOUT_MS) {
            scenario.readStatus()
            scenario.control.state().boluses.size > before
        }

        val corrections = scenario.control.state().boluses.drop(before)
        corrections.forEach { assertWithMessage("a correction is one pulse").that(it).isWithin(0.001).of(PULSE_UNITS) }
        assertWithMessage("no more corrections than the pod fell behind").that(corrections.size).isAtMost(CYCLES)
    }

    /**
     * Also checks that the driver counts the pulses of the bolus as bolus after the restart. A real Dash pod
     * (2026-12-21) had 16 bolus pulses counted as basal: the record of the bolus was not stored before the kill. Nothing
     * here can make the driver reset the count (that happens only before a basal correction, after a temp basal), so
     * the difference after the bolus is that of the basal alone: less than the 2 pulses at which the driver resets it.
     */
    @Test
    @AppRestart
    override fun appKilledDuringABolus() {
        super.appKilledDuringABolus()
        if (AppScenario.killRestartPart() != 2) return
        assertWithMessage("basal the pod gave minus the basal it should have given, after the restart")
            .that(abs(pump.basalDrift())).isLessThan(2 * PULSE_UNITS)
    }

    /**
     * A pod with a fault gives no insulin, so the basal it should give stays as it is. A real Dash pod (2026-12-20) showed
     * a shortfall after its fault that grew with the profile basal, and was not real. Takes some minutes: the basal grows
     * with the phone's clock.
     */
    @Test
    fun aPodWithAFaultAddsNoExpectedBasal() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("the pod gets an occlusion").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        scenario.readStatusOnNewLink()
        val atFault = pump.basalDrift()

        // At the test basal rate the basal grows by more than 0.01 U in this time.
        Thread.sleep(FAULT_WAIT_MS)
        scenario.readStatus()

        assertWithMessage("basal difference after ${FAULT_WAIT_MS / 1000} s on a pod with a fault")
            .that(pump.basalDrift()).isWithin(0.001).of(atFault)
        // The alarm screen or its notification would stay into the next test.
        testGraphs.uiInteraction.stopAlarm("scenario end")
    }

    private companion object {

        const val FAULT_WAIT_MS = 90_000L
        const val BOLUS = 0.5
        const val STOPPED_BOLUS = 2.0
        const val POD_STOPS_AT = 0.5

        const val CYCLES = 3
        const val CORRECTION_TEMP_BASAL_RATE = 2.0
        const val PULSE_UNITS = 0.05
        const val HOUR_MS = 3_600_000.0
        const val CANCEL_BEFORE_PULSE_MS = 10_000L
        /** The driver waits 2 minutes between two corrections. */
        const val CORRECTION_TIMEOUT_MS = 5 * 60_000L
    }
}
