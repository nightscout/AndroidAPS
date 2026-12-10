package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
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

    @Ignore("A pod is deactivated at its unpair and stops all insulin, so the same pod is never paired again")
    @Test
    override fun aPumpPairedAgainKeepsWhatItRuns() {
    }

    @Ignore("Acceptance A1: Omnipod alarms are not pump alerts yet; it moves with acceptance v2")
    @Test
    override fun anOcclusionIsARingingAlert() {
    }
}
