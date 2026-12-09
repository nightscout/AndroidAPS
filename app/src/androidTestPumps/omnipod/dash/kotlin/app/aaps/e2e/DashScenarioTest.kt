package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Omnipod Dash driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class DashScenarioTest : AbstractPumpScenarioTest() {

    override fun pumpUnderTest(): PumpUnderTest = DashPumpUnderTest()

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
        scenario.readStatus()

        assertWithMessage("the pod gave only the first bolus").that(scenario.control.state().boluses).hasSize(1)
        scenario.checkBolusRecords(PumpScenario.BOLUS_TIMEOUT)
    }

    private companion object {

        const val BOLUS = 0.5
    }
}
