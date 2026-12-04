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
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The Dana RS screens with the emulator as a Dana-i, see [AbstractPumpUiTest]. */
class DanaRSUiTest : AbstractPumpUiTest() {

    override fun pumpUnderTest(): PumpUnderTest = DanaRSPumpUnderTest()
    override fun screens(): PumpScreens = DanaRSScreens

    /**
     * Acceptance R14, run on the emulator (decided 2026-12-04: an alarm that does no harm is hard to make on a real
     * Dana-i, and the AAPS side is the same). A Dana alarm is an event (decided 2026-12-01): its alarm screen tells the
     * user to confirm it on the pump too, its card rings, and the screen has no silence lengths but "Mute for 5 minutes",
     * which quiets it and brings it back in 5 minutes, and "Silence alarm", which answers it and ends it in AAPS (the
     * acceptance exception of every Dana driver for A4 and A5). Two alarms, one for each button.
     */
    @Test
    fun aPumpAlarmRingsAndIsMutedOrAnswered() {
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = PUMP_MANAGEMENT)
            screen.openVia(PUMP_MANAGEMENT, expect = DanaRSScreens.unpairedMark, exact = true)
            DanaRSScreens.pair(screen, scenario)
            screen.waitForExactOrThrow(DanaRSScreens.pairedMark, COMMAND_TIMEOUT)

            raise(EmulatedAlarm.OCCLUSION)
            screen.clickButton(MUTE_5_MIN)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the muted alarm keeps its card, without sound") { alertCards().size == 1 && alertCards().none { it.sound != null } }

            raise(EmulatedAlarm.EMPTY_RESERVOIR)
            screen.clickButton(SILENCE_ALARM)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the answered alarm is over, the muted one stays without sound") {
                alertCards().size == 1 && alertCards().none { it.sound != null }
            }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_DanaRsAlarm")))
            throw t
        } finally {
            activity.close()
        }
    }

    /** The pump raises [alarm]. AAPS learns of it at the latest at its next connection: its alarm screen opens and its card rings. */
    private fun raise(alarm: EmulatedAlarm) {
        assertWithMessage("the pump raises $alarm").that(scenario.control.raise(alarm)).isTrue()
        scenario.readStatusOnNewLink()
        screen.waitForExactOrThrow(CONFIRM_ON_PUMP, COMMAND_TIMEOUT)
        screen.waitForExactOrThrow(MUTE_5_MIN, COMMAND_TIMEOUT)
        screen.waitForExactOrThrow(SILENCE_ALARM, COMMAND_TIMEOUT)
        scenario.awaitTrue("the card of $alarm rings") { alertCards().any { it.sound != null } }
    }

    private fun awaitAlarmScreenClosed() = scenario.awaitTrue("the alarm screen closed") { device.findObject(By.text(SILENCE_ALARM)) == null }

    private fun alertCards() = testGraphs.notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private companion object {

        const val PUMP_MANAGEMENT = "Pump"
        const val CONFIRM_ON_PUMP = "Confirm the alarm on the pump too."
        const val MUTE_5_MIN = "Mute for 5 minutes"
        const val SILENCE_ALARM = "Silence alarm"
    }
}

/**
 * The Dana RS pairing wizard and overview: Pairing (BLE scan → the pump → the BLE5 pairing, which a Dana-i does with no
 * PIN), Pump history, and Unpair with its confirm dialog. A Dana is suspended and refilled on the pump itself, so the
 * screens have no suspend and no reservoir change.
 *
 * The PIN and error steps of the wizard, which a Dana-i never shows, are in `DanaRSPairWizardUiTest`. The user options
 * and the insulin dialogs are in `DanaRsEmulatorUiTest`.
 */
object DanaRSScreens : PumpScreens {

    override val unpairedMark = "Pairing"
    override val pairedMark = "Unpair"

    override fun pair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia(unpairedMark, expect = "Select your pump")    // the wizard opens and scans
        // The emulator advertises one Dana-i, named UHH… as a real one. One tap: the row goes once the pairing starts.
        screen.click("UHH")
        screen.assertVisibleContains("Pairing successful", COMMAND_TIMEOUT)
        screen.openVia("Done", expect = pairedMark, exact = true)
    }

    override fun visitHistory(screen: ScreenDriver): Boolean {
        // The "Alarms" chip, not "Refresh": the overview has a "Refresh" of its own.
        screen.openVia("Pump history", expect = "Alarms")
        return true
    }

    override fun suspend(screen: ScreenDriver): Boolean = false

    override fun resume(screen: ScreenDriver) = Unit

    override fun otherFlows(screen: ScreenDriver, scenario: PumpScenario) = Unit

    override fun unpair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia(pairedMark, expect = "Reset pairing information?", exact = true)
        screen.click("OK")
        screen.waitForExactOrThrow(unpairedMark, COMMAND_TIMEOUT)
    }
}
