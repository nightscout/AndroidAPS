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
import app.aaps.pump.equil.di.EquilAccessors
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The Equil screens, see [AbstractPumpUiTest]. */
class EquilUiTest : AbstractPumpUiTest() {

    override fun pumpUnderTest(): PumpUnderTest = EquilPumpUnderTest()
    override fun screens(): PumpScreens = EquilScreens

    /**
     * Acceptance R14, run on the emulator: no alarm that does no harm could be made on the desk Equil, and the AAPS side is
     * the same. An Equil alarm comes from the pump log and is an event (`EquilAlerts`): its card rings, and its alarm
     * screen has "Dismiss", which answers it and ends it in AAPS, and "Silence for 5 min", which quiets it and brings it
     * back in 5 minutes. A blockage twice: once answered, the next one is a new alarm.
     */
    @Test
    fun aPumpAlarmIsDismissedOrSilenced() {
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = PUMP_MANAGEMENT)
            screen.openVia(PUMP_MANAGEMENT, expect = EquilScreens.unpairedMark, exact = true)
            EquilScreens.pair(screen, scenario)
            screen.waitForExactOrThrow(EquilScreens.pairedMark, COMMAND_TIMEOUT)
            scenario.awaitQueueIdle()

            raiseBlockage()
            screen.clickButton(DISMISS)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the dismissed alarm is over") { alertCards().isEmpty() }

            raiseBlockage()
            screen.clickButton(SILENCE_5_MIN)
            awaitAlarmScreenClosed()
            scenario.awaitTrue("the silenced alarm keeps its card, without sound") { alertCards().size == 1 && alertCards().none { it.sound != null } }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_EquilAlarm")))
            throw t
        } finally {
            activity.close()
        }
    }

    /** The pump logs a blockage. AAPS reads it at its next connection: its alarm screen opens and its card rings. */
    private fun raiseBlockage() {
        assertWithMessage("the pump logs a blockage").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        scenario.readStatusOnNewLink()
        screen.waitForExactOrThrow(SILENCE_5_MIN, COMMAND_TIMEOUT)
        screen.waitForExactOrThrow(DISMISS, COMMAND_TIMEOUT)
        scenario.awaitTrue("the card of the blockage rings") { alertCards().any { it.sound != null } }
    }

    private fun awaitAlarmScreenClosed() = scenario.awaitTrue("the alarm screen closed") { device.findObject(By.text(SILENCE_5_MIN)) == null }

    private fun alertCards() = testGraphs.notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private companion object {

        const val PUMP_MANAGEMENT = "Pump"
        const val SILENCE_5_MIN = "Silence for 5 min"
        const val DISMISS = "Dismiss"
    }
}

/**
 * The Equil wizards and overview: PAIR (ASSEMBLE → BLE scan → PASSWORD → FILL → ATTACH → AIR → CONFIRM, the genuine ~13
 * command activation chain), History with both tabs, Suspend and Resume, CHANGE_INSULIN with the same infusion set
 * (PURGE_AIR before ATTACH and no AIR step, the branch pairing never takes) and UNPAIR (DETACH → CONFIRM → result).
 *
 * The FILL/AIR "Next" only enables after its async command settles, so [ScreenDriver.openVia] retries there.
 */
object EquilScreens : PumpScreens {

    override val unpairedMark = "Pair"
    override val pairedMark = "Unpair device"

    private val equilManager get() = (testGraphs.rootGraph as EquilAccessors).equilManager

    override fun pair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia("Pair", expect = "Pair Equil patch pump")   // overview "Pair" → ASSEMBLE header
        screen.openVia("Next", expect = "Select your pump")        // ASSEMBLE → BLE_SCAN

        // BLE_SCAN: the emulator advertises one device row "Equil - A#####".
        screen.openVia("Equil -", expect = "Enter password for")   // tap device row (prefix) → PASSWORD

        // PASSWORD: an empty code is accepted; "Pair" runs getVersion → pair → pumpSettings, a command chain, so one click.
        screen.click("Pair")
        screen.assertVisibleContains("Please prime the reservoir", COMMAND_TIMEOUT)  // FILL

        // FILL: "Prime/Fill" runs the fill loop; the emulator's resistance completes it, then the primary relabels to "Next".
        screen.click("Prime/Fill")
        screen.waitForVisibleOrThrow("Next", COMMAND_TIMEOUT)
        screen.openVia("Next", expect = "attach the pump to the base")   // FILL → ATTACH
        screen.openVia("Next", expect = "purge the air")                 // ATTACH → AIR (equil_hint1 body)

        // AIR: the purge is optional, so "Next" works without it (the emulator scenarios run the purge). "Next" runs
        // the alarm → basal → time → firmware tail into CONFIRM. Each attempt's wait outlasts the tail chain, so it never
        // double-fires.
        screen.openVia("Next", expect = "to your body", attempts = 6)    // AIR → CONFIRM

        // CONFIRM: "Finish" runs insulin → model → final settings → saveActivation, then the wizard closes back to the
        // overview, now paired.
        screen.openVia("Finish", expect = pairedMark, attempts = 4, exact = true)
    }

    override fun visitHistory(screen: ScreenDriver): Boolean {
        screen.openVia("History", expect = "History action")   // command history tab
        screen.click("Equil history")                          // pump events tab
        screen.assertVisibleContains("Equil history")
        return true
    }

    override fun suspend(screen: ScreenDriver): Boolean {
        screen.openVia("Suspend", expect = "Resume delivery", exact = true)
        return true
    }

    override fun resume(screen: ScreenDriver) {
        screen.click("Resume delivery")
        screen.waitForExactOrThrow("Suspend", COMMAND_TIMEOUT)
    }

    /** A new reservoir in the same infusion set: the air is purged before the pump is attached, no AIR step after it. */
    override fun otherFlows(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia("Change reservoir", expect = "Will you also put on a new infusion set")
        screen.click("No, only reservoir or battery")
        // "Next" runs the change command, which moves the plunger back: once.
        screen.click("Next")
        screen.assertVisibleContains("Please assemble the pump", COMMAND_TIMEOUT)  // ASSEMBLE ("Change cartridge")
        screen.openVia("Next", expect = "Please prime the reservoir")                // ASSEMBLE → FILL
        screen.click("Prime/Fill")
        screen.waitForVisibleOrThrow("Next", COMMAND_TIMEOUT)
        screen.openVia("Next", expect = "Purge air")                                 // FILL → PURGE_AIR
        // "Purge air" is the title of the screen too. The text of "Next" is hidden while the command runs.
        screen.clickButton("Purge air")
        screen.waitForExactOrThrow("Next", COMMAND_TIMEOUT)
        screen.openVia("Next", expect = "attach the pump to the base")               // PURGE_AIR → ATTACH
        screen.openVia("Next", expect = "to your body")                              // ATTACH → CONFIRM, no AIR
        screen.openVia("Finish", expect = pairedMark, attempts = 4, exact = true)    // back to the paired overview
        assertThat(scenario.control.state().suspended).isFalse()
    }

    override fun unpair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia(pairedMark, expect = "plunger to retract")    // UNPAIR_DETACH
        // "Next" runs the detach command, "Finish" the unpair: each once.
        screen.click("Next")
        screen.assertVisibleContains("relinquish control", COMMAND_TIMEOUT)  // UNPAIR_CONFIRM
        screen.click("Finish")
        screen.assertVisibleContains("Device unpaired", COMMAND_TIMEOUT)    // the result
        screen.click("Finish")
        screen.waitForExactOrThrow(unpairedMark, COMMAND_TIMEOUT)
        assertThat(equilManager.equilState?.serialNumber ?: "").isEmpty()
    }
}
