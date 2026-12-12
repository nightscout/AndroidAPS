package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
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
}
