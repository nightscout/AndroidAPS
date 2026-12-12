package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The Equil driver against its emulator, through the real command queue. See [AbstractPumpScenarioTest]. */
@RunWith(AndroidJUnit4::class)
class EquilScenarioTest : AbstractPumpScenarioTest() {

    override fun pumpUnderTest(): PumpUnderTest = EquilPumpUnderTest()

    /**
     * A user chooses a profile before the first pairing. AAPS runs it with no alarm: the driver refused it once, and
     * the "Profile not set in the pump" alarm rang before any pump was paired. The pairing then writes it.
     */
    @Test
    fun aProfileChosenBeforeThePairingRingsNoAlarm() {
        scenario.bringUp()
        scenario.awaitTrue("AAPS runs the profile") {
            runBlocking { testGraphs.persistenceLayer.getEffectiveProfileSwitchActiveAt(testGraphs.dateUtil.now()) } != null
        }
        scenario.checkNoAlarm(CoreAlert.PROFILE_UPDATE_FAILED)

        scenario.pair()
        scenario.checkNoAlarm(CoreAlert.PROFILE_UPDATE_FAILED)
    }

    @Ignore(
        "Not looked at on a real Equil whether it goes on with a temp basal after its unpair, which detaches it. The " +
            "driver reads the log on from where it was, so a new pairing does not read the start of the temp basal again"
    )
    @Test
    override fun aPumpPairedAgainKeepsWhatItRuns() {
    }

    @Ignore("How a real Equil goes on after a blockage during a bolus was never seen, and it cannot be made on a real pump")
    @Test
    override fun aBolusThePumpStopsCountsWhatItGave() {
    }

    @Ignore("Not looked at whether an Equil can give a bolus without the app, so the emulator does not")
    @Test
    override fun aBolusGivenOnThePumpIsImported() {
    }

    @Ignore("Not looked at whether an Equil can stop the insulin without the app, so the emulator does not")
    @Test
    override fun aSuspendOnThePumpIsRecorded() {
    }
}
