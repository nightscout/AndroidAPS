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

    /**
     * D10 on the emulator: the pump is unpaired right after a status read, while the queue still holds its link. The
     * unpair (detach, then unpair) runs through the queue, and the link must close when the queue is empty, or the next
     * pairing does not find the pump. A real Diaconn G8 stayed connected after such an unpair (2026-12-11). No temp
     * basal here: whether a real Equil keeps one after the detach was never seen, see [aPumpPairedAgainKeepsWhatItRuns].
     */
    @Test
    fun anUnpairRightAfterAReadLeavesNoLinkAndThePumpIsPairedAgain() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("status read").that(scenario.readStatus().success).isTrue()
        assertWithMessage("the queue still holds the link").that(scenario.control.state().linkUp).isTrue()

        scenario.unpair()
        scenario.checkLinkClosed()

        scenario.pair()
        assertWithMessage("status read after the new pairing").that(scenario.readStatus().success).isTrue()
    }

    @Ignore("A real Equil does not keep its temp basal: its unpair detaches it, see aTempBasalEndsWithTheUnpairOnThePumpAndInAaps")
    @Test
    override fun aPumpPairedAgainKeepsWhatItRuns() {
    }

    /**
     * R15 for Equil. Its unpair detaches the pump first, and a real Equil ran no temp basal after the detach and a new
     * pairing (2026-12-12, firmware 5.4). AAPS ends the temp basal at the detach, so after the new pairing neither the
     * pump nor AAPS has one.
     */
    @Test
    fun aTempBasalEndsWithTheUnpairOnThePumpAndInAaps() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("temp basal").that(scenario.tempBasal(TEMP_BASAL_RATE, TEMP_BASAL_MINUTES).success).isTrue()
        scenario.checkTempBasal()

        scenario.unpair()
        assertWithMessage("the detach ends the temp basal on the pump").that(scenario.control.state().tempBasal).isNull()
        // A user needs more than the 5 s that the queue keeps the link of the unpair. A new pairing on that link gets an
        // answer of the ended session from the emulator; what a real Equil answers there was never seen.
        scenario.checkLinkClosed()
        scenario.pair()

        assertWithMessage("status read after the new pairing").that(scenario.readStatus().success).isTrue()
        scenario.checkTempBasal()
        scenario.checkNoBurst()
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

        /** Not the base rate of the test profile: a temp basal at the base rate is no temp basal. */
        const val TEMP_BASAL_RATE = 0.25
        const val TEMP_BASAL_MINUTES = 30
    }
}
