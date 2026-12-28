package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Omnipod Dash driver against its emulator, through the real command queue. See [AbstractOmnipodScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class DashScenarioTest : AbstractOmnipodScenarioTest() {

    private lateinit var pump: DashPumpUnderTest

    override fun pumpUnderTest(): PumpUnderTest = DashPumpUnderTest().also { pump = it }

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
     * The pod ran empty and stopped, and AAPS does not know it yet. The user gives a bolus. The pod answers it with its
     * fault: AAPS counts no insulin, says that the bolus was not given, and raises the alarm of the pod. Seen on a real
     * pod on 2026-12-24 (firmware 4.10.0).
     */
    @Test
    fun aBolusToAPodWithAFaultThatAapsHasNotSeenIsReportedAsNotGiven() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("the pod stops").that(scenario.control.raise(EmulatedAlarm.EMPTY_RESERVOIR)).isTrue()
        scenario.checkNoAlarm(OmnipodAlertKind.EMPTY_RESERVOIR)

        val wentThrough = scenario.userBolus(BOLUS)

        assertWithMessage("the bolus is reported as given").that(wentThrough).isFalse()
        assertWithMessage("the pod gave nothing").that(scenario.control.state().boluses).isEmpty()
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
        scenario.checkAlarm()
        scenario.checkAlarm(OmnipodAlertKind.EMPTY_RESERVOIR)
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
    }
}
