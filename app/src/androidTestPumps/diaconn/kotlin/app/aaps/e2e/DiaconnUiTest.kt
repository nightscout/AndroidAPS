package app.aaps.e2e

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import app.aaps.ComposeMainActivity
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.di.testGraphs
import app.aaps.e2e.ScreenDriver.Companion.COMMAND_TIMEOUT
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.e2e.ui.AbstractPumpUiTest
import app.aaps.e2e.ui.PumpScreens
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorPeripheral
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The Diaconn G8 screens, see [AbstractPumpUiTest]. */
class DiaconnUiTest : AbstractPumpUiTest() {

    override fun pumpUnderTest(): PumpUnderTest = DiaconnPumpUnderTest()
    override fun screens(): PumpScreens = DiaconnScreens

    /**
     * Acceptance R14, run on the emulator: a G8 raises no alarm that does no harm on demand, and the AAPS side is the
     * same. A Diaconn alarm is an event (`DiaconnAlerts`): its card rings, and its alarm screen has no silence lengths
     * but "Silence alarm", which answers it and ends it in AAPS, and "Mute for 5 minutes", which quiets it and brings it
     * back in 5 minutes. An occlusion, the one report the emulator sends as critical, twice: once answered, the next
     * one is a new alarm.
     */
    @Test
    fun aPumpAlarmIsAnsweredOrMuted() {
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = PUMP_MANAGEMENT)
            screen.openVia(PUMP_MANAGEMENT, expect = DiaconnScreens.unpairedMark, exact = true)
            DiaconnScreens.pair(screen, scenario)
            screen.waitForExactOrThrow(DiaconnScreens.pairedMark, COMMAND_TIMEOUT)
            // The status read of the new pump and the profile write after it, for which the driver waits 30 s: the link
            // stays up until they are done, and the alarm is read on a new link.
            scenario.awaitQueueIdle(PAIR_TIMEOUT)

            raiseOcclusion()
            screen.clickButton(SILENCE_ALARM)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the answered alarm is over") { alertCards().isEmpty() }

            raiseOcclusion()
            screen.clickButton(MUTE_5_MIN)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the muted alarm keeps its card, without sound") { alertCards().size == 1 && alertCards().none { it.sound != null } }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_DiaconnAlarm")))
            throw t
        } finally {
            activity.close()
        }
    }

    /** The pump reports an occlusion. AAPS learns of it at the latest at its next connection: its alarm screen opens and its card rings. */
    private fun raiseOcclusion() {
        assertWithMessage("the pump reports an occlusion").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        scenario.readStatusOnNewLink()
        screen.waitForExactOrThrow(MUTE_5_MIN, COMMAND_TIMEOUT)
        screen.waitForExactOrThrow(SILENCE_ALARM, COMMAND_TIMEOUT)
        scenario.awaitTrue("the card of the occlusion rings") { alertCards().any { it.sound != null } }
    }

    private fun awaitAlarmScreenClosed() = scenario.awaitTrue("the alarm screen closed") { device.findObject(By.text(SILENCE_ALARM)) == null }

    private fun alertCards() = testGraphs.notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private companion object {

        const val PUMP_MANAGEMENT = "Pump"
        const val MUTE_5_MIN = "Mute for 5 minutes"
        const val SILENCE_ALARM = "Silence alarm"

        /** The status read of a new pump and a profile write with the 30 s the driver waits after it, as `DiaconnPumpUnderTest`. */
        const val PAIR_TIMEOUT = 90_000L
    }
}

/**
 * The Diaconn G8 pairing wizard (a scan, the pump picked, done), its pump history with a record read from the pump, a
 * pump setting saved to the pump, and the unpair confirmation. The pump has no stop of the insulin in AAPS, so there is no
 * suspend flow. The treatment dialogs are the same for every pump and get their one pass in `DanaRsEmulatorUiTest`.
 */
object DiaconnScreens : PumpScreens {

    override val unpairedMark = "Pair"
    override val pairedMark = "Unpair"

    override fun pair(screen: ScreenDriver, scenario: PumpScenario) {
        DiaconnPumpUnderTest.forgetEarlierPumps()
        // The emulator advertises one pump, "DIACONN-" and its serial number.
        screen.openVia(unpairedMark, expect = "DIACONN-")
        screen.openVia("DIACONN-", expect = "Pairing successful!")
        // The plugin reads the new pump after the wizard; the overview then offers the unpair.
        screen.openVia("OK", expect = pairedMark, attempts = 4, exact = true)
        // A bolus given on the pump itself, for the history screen to read from the pump log.
        if (!scenario.control.bolusOnPump(HISTORY_BOLUS)) throw AssertionError("The emulator gave no bolus on the pump")
    }

    /** The bolus list of the history: Refresh reads the pump log, and the bolus given on the pump is in it. */
    override fun visitHistory(screen: ScreenDriver): Boolean {
        screen.openVia("Pump history", expect = "Alarms")
        screen.openVia("Alarms", expect = "Boluses")
        screen.openVia("Boluses", expect = "Refresh")
        screen.openVia("Refresh", expect = HISTORY_BOLUS_SHOWN)
        return true
    }

    /**
     * The pump settings: the system Back leads back to the overview, and the alarm set to vibrate is saved to the pump (a
     * setting with its confirm), after which the screen goes back to the overview by itself.
     */
    override fun otherFlows(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia("Diaconn pump Settings", expect = "LCD on time")
        screen.pressBack()
        if (!screen.waitForExact(pairedMark)) throw AssertionError("System Back on the pump settings did not lead to the pump overview")

        screen.openVia("Diaconn pump Settings", expect = "LCD on time")
        val pump = (scenario.control as DiaconnEmulatorPeripheral).pumpState
        screen.click("vibrate")
        // The first Save on the screen is the one of the alarm.
        screen.click("Save")
        scenario.awaitTrue("the pump alarm is set to vibrate", COMMAND_TIMEOUT) { pump.beepAndAlarm == VIBRATE }
        if (!screen.waitForExact(pairedMark, COMMAND_TIMEOUT)) throw AssertionError("A saved pump setting did not lead back to the pump overview")
    }

    override fun unpair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia(pairedMark, expect = "Reset pairing information?", exact = true)
        screen.click("OK")
        screen.waitForExactOrThrow(unpairedMark, COMMAND_TIMEOUT)
    }

    private const val HISTORY_BOLUS = 0.5
    private const val HISTORY_BOLUS_SHOWN = "0.50 U"

    /** The alarm setting of the pump: 1 sound, 2 vibrate, 3 silent. */
    private const val VIBRATE = 2
}
