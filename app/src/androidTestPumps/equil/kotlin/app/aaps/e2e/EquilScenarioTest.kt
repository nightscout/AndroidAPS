package app.aaps.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.equil.emulator.EquilEmulatorPeripheral
import app.aaps.pump.equil.emulator.EquilPumpState
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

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

    /**
     * The pump clock drifted, or stayed behind after a battery change. The driver sees it in the advertisement of the
     * next link and sets the clock, so the pump's records get the right time again.
     */
    @Test
    fun aPumpClockThatIsOffIsSetAgain() {
        scenario.bringUp()
        scenario.pair()
        // The pairing set the clock. For 30 s after a set the driver trusts no advertisement: it can still show the old clock.
        SystemClock.sleep(AFTER_CLOCK_SET_MS)
        assertWithMessage("the pump clock moves").that(scenario.control.shiftPumpClock(CLOCK_OFF_MS)).isTrue()

        scenario.readStatusOnNewLink()

        scenario.awaitTrue("the driver sets the pump clock") { abs(pumpState.clockOffsetMs) < CLOCK_SET_MS }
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

    private val pumpState: EquilPumpState get() = (scenario.control as EquilEmulatorPeripheral).pumpState

    private companion object {

        const val AFTER_CLOCK_SET_MS = 31_000L
        const val CLOCK_OFF_MS = 5 * 60_000L

        /** The set sends whole seconds, and the link takes a moment. */
        const val CLOCK_SET_MS = 5_000L
    }
}
