package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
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

    private companion object {

        const val TEMP_BASAL_RATE = 1.0
        const val TEMP_BASAL_MINUTES = 30
        const val MAX_BASAL_UNITS = 2
        const val MAX_BOLUS_UNITS = 10
        const val HALF_UNIT_MILLIUNITS = 500
    }
}
