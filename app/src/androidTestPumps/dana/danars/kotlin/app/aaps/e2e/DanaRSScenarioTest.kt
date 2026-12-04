package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Dana RS driver against its emulator as a Dana-i, through the real command queue. See [AbstractPumpScenarioTest].
 *
 * The alarm scenarios run on the emulator's guess of when a Dana-i sends an alarm (UNVERIFIED, see
 * `DanaRsPumpSide.raise`); the codes are the protocol spec's.
 */
@RunWith(AndroidJUnit4::class)
class DanaRSScenarioTest : AbstractPumpScenarioTest() {

    override fun pumpUnderTest(): PumpUnderTest = DanaRSPumpUnderTest()

    @Ignore("How a real Dana goes on when it stops a bolus by itself, as at an occlusion, was never seen, and it cannot be made on a real pump")
    @Test
    override fun aBolusThePumpStopsCountsWhatItGave() {
    }

    /**
     * The same pump paired again in the wizard without an unpair, as a user does when the link stops working. AAPS keeps
     * the temp basal the pump still runs. A real Dana-i2 showed the fault on 2026-12-03: the pairing ended the 0 % temp
     * basal in AAPS, the pump went on with it, and the history read after the pairing left it ended.
     */
    @Test
    fun theSamePumpPairedAgainKeepsItsTempBasal() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(LOW_TEMP_BASAL_RATE, TEMP_BASAL_MINUTES).success).isTrue()
        scenario.checkTempBasal()

        pumpUnderTest().pair(scenario)

        assertWithMessage("the pump still runs the temp basal").that(scenario.control.state().tempBasal).isNotNull()
        assertWithMessage("status read after the pairing").that(scenario.readStatus().success).isTrue()
        scenario.checkTempBasal()
        scenario.checkNoBurst()
    }

    private companion object {

        /** Below the basal of the test profile, so that the pump runs a temp basal. */
        const val LOW_TEMP_BASAL_RATE = 0.25
        const val TEMP_BASAL_MINUTES = 30
    }
}
