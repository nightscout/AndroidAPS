package app.aaps.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.emulator.EmulatedPodRadio
import app.aaps.pump.omnipod.emulator.EmulatedPodState
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Omnipod 5 driver against its emulator, through the real command queue. See [AbstractOmnipodScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class O5ScenarioTest : AbstractOmnipodScenarioTest() {

    private lateinit var pump: O5PumpUnderTest

    override fun pumpUnderTest(): PumpUnderTest = O5PumpUnderTest().also { pump = it }

    override fun basalDrift(): Double = pump.basalDrift()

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
     * A pairing that ends as done, but whose key never gives a session: seen on a real pod on 2026-11-16. The first
     * activation step then fails. The user runs it again, and the driver must pair the pod again and activate it. Before
     * the fix the pairing could only be cleared with "Discard Pod".
     */
    @Test
    fun aPairingWhoseKeyGivesNoSessionIsMadeAgain() {
        scenario.bringUp()
        val pod = (scenario.control as EmulatedPodRadio).emulator
        assertWithMessage("fault").that(pod.loseNextPairingKey()).isTrue()
        pump.initializePodRetries = 1

        scenario.pair()
        assertWithMessage("tries of the first activation step that failed").that(pump.initializePodFailures).isEqualTo(1)

        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()
        scenario.checkStatusShown()
        assertWithMessage("bolus").that(scenario.userBolus(BOLUS)).isTrue()
        scenario.checkBolusRecords()
        scenario.checkNoAlarm()
    }

    /**
     * A profile write between the two activation steps: seen on a real pod on 2026-11-16. The keep alive worker asked for
     * one during the first step, and it ran right after it. The pod got its basal program before the cannula step, and
     * AAPS showed "Data is coming from different pump". The driver must send the pod nothing then: the second step
     * programs the basal.
     */
    @Test
    fun aProfileWriteBetweenTheActivationStepsDoesNotReachThePod() {
        scenario.bringUp()
        var commandsSent = -1
        var basalBetweenTheSteps: List<Double>? = null
        pump.betweenActivationSteps = {
            scenario.awaitQueueIdle()
            val before = scenario.control.state().commands
            // As the keep alive worker does when the pump does not have the profile.
            testGraphs.rxBus.send(EventProfileChangeRequested())
            // The request is handled on another thread: give it time to reach the queue, then let the queue end.
            SystemClock.sleep(REQUEST_WAIT_MS)
            scenario.awaitQueueIdle()
            val state = scenario.control.state()
            commandsSent = state.commands - before
            basalBetweenTheSteps = state.basal
        }

        scenario.pair()

        assertWithMessage("commands the pod got between the two activation steps").that(commandsSent).isEqualTo(0)
        assertWithMessage("basal program of the pod between the two activation steps").that(basalBetweenTheSteps).isNull()
        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()
        scenario.checkStatusShown()
        // A failed profile write is an alert of the queue; a write the pod did not confirm is a pump alert of the driver.
        scenario.checkNoAlarm(CoreAlert.PROFILE_UPDATE_FAILED)
        scenario.checkNoAlarm(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        scenario.checkNoCard(NotificationId.WRONG_PUMP_DATA)
    }

    /**
     * The pod gives the bolus and its answer is lost. The bolus is counted, and it is also reported as given: the driver
     * reads the pod before it builds the result.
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
     * The pod gives the bolus, its answer is lost, and the answer to the status read after it is lost too. The driver
     * does not know yet what the pod did. As Dash, it reports the whole amount as given, and "bolus failed" does not
     * ring: that alarm would ask the user to give again what the pod has given. The next status read settles the bolus.
     */
    @Test
    fun aBolusWhoseAnswerAndCheckAreLostIsReportedAsGivenWithNoBolusAlarm() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("lost answer").that(scenario.control.loseAnswer(EmulatedCommand.BOLUS_START)).isTrue()
        assertWithMessage("lost check").that(scenario.control.loseAnswer(EmulatedCommand.STATUS)).isTrue()

        assertWithMessage("the bolus went through")
            .that(scenario.await(scenario.startUserBolus(BOLUS), TWO_LOST_ANSWERS_TIMEOUT)).isTrue()
        scenario.awaitTrue("the pod ended the bolus", PumpScenario.BOLUS_TIMEOUT) { !scenario.control.state().bolusRunning }
        scenario.readStatus()

        assertWithMessage("the pod gave the bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords()
        scenario.checkNoAlarm()
        scenario.checkNoAlarm(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
    }

    /**
     * A pod with a fault answers the deactivation with its alarm status, which says "deactivated": seen on a real pod
     * on 2026-12-16. The driver took that answer for a failed deactivation, so the wizard offered only "Discard Pod"
     * for a pod that was deactivated.
     */
    @Test
    fun aPodWithAFaultIsDeactivatedWithNoDiscard() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("the pod raises a fault").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        scenario.readStatusOnNewLink()
        // The alarm screen or its notification would stay into the next test.
        testGraphs.uiInteraction.stopAlarm("scenario")

        scenario.unpair()

        assertWithMessage("the deactivation failed and the pod was discarded").that(pump.lastUnpairDiscarded).isFalse()
        assertWithMessage("the pod is deactivated")
            .that((scenario.control as EmulatedPodRadio).emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_DEACTIVATED)
    }

    /** A bolus start that never reaches the pod, after an earlier bolus on the same pod, is reported as not given. */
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
        scenario.readStatus()

        assertWithMessage("the pod gave only the first bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    /**
     * The pod takes the bolus and its answer is lost. Then the pod stops the bolus on its own, as at an occlusion, so
     * the read that would confirm the bolus gets the fault of the pod. AAPS must count what the pod gave, and must
     * tell the user that the bolus was not given in full.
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

    private companion object {

        const val BOLUS = 0.5
        const val STOPPED_BOLUS = 2.0
        const val POD_STOPS_AT = 0.5

        /** From the request for a profile write to its command in the queue. It takes well under a second. */
        const val REQUEST_WAIT_MS = 3_000L

        /**
         * The driver waits 75 s for a bolus answer that never comes, and 75 s more for the answer to the status read
         * after it (measured on the emulator, 2026-12-16). That is more than [PumpScenario.BOLUS_TIMEOUT].
         */
        const val TWO_LOST_ANSWERS_TIMEOUT = 240_000L
    }
}
