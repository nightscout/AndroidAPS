package app.aaps.e2e

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import app.aaps.ComposeMainActivity
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.di.testGraphs
import app.aaps.e2e.ScreenDriver.Companion.COMMAND_TIMEOUT
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.e2e.ui.AbstractPumpUiTest
import app.aaps.e2e.ui.PumpScreens
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** The Medtrum screens, see [AbstractPumpUiTest]. */
class MedtrumUiTest : AbstractPumpUiTest() {

    override fun pumpUnderTest(): PumpUnderTest = MedtrumPumpUnderTest()
    override fun screens(): PumpScreens = MedtrumScreens

    /**
     * Acceptance R14, run on the emulator: a real patch reaches its hourly maximum only with that much insulin given. The
     * alarm is a condition: the patch gives no insulin until the user resets it, on the alarm screen or on the overview.
     */
    @Test
    fun aPatchAtItsMaximumIsResetOnTheAlarmScreen() {
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = PUMP_MANAGEMENT)
            screen.openVia(PUMP_MANAGEMENT, expect = MedtrumScreens.unpairedMark, exact = true)
            MedtrumScreens.pair(screen, scenario)
            screen.waitForExactOrThrow(MedtrumScreens.pairedMark, COMMAND_TIMEOUT)
            scenario.awaitQueueIdle()

            patch(scenario).reachMaximum(daily = false)
            scenario.readStatusOnNewLink()
            screen.waitForExactOrThrow(SILENCE_FOR, COMMAND_TIMEOUT)
            scenario.awaitTrue("the card of the alarm rings") { alertCards().any { it.sound != null } }
            assertWithMessage("the patch stopped").that(scenario.control.state().suspended).isTrue()

            screen.clickButton(RESET)
            scenario.awaitTrue("the patch runs again", COMMAND_TIMEOUT) { !scenario.control.state().suspended }
            scenario.awaitTrue("the alarm is over", COMMAND_TIMEOUT) { alertCards().isEmpty() }
            scenario.awaitTrue("the alarm screen closed") { device.findObject(By.text(SILENCE_FOR)) == null }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_MedtrumAlarm")))
            throw t
        } finally {
            activity.close()
        }
    }

    /**
     * A used patch that the user tries again has a fault before its activation. The wizard says what to do, and nothing rings:
     * a real patch rang three times in the middle of the wizard (2026-12-31). The next patch is then activated as always.
     */
    @Test
    fun aPatchThatIsDeadBeforeItsActivationIsExplainedByTheWizard() {
        val activity = ActivityScenario.launch(ComposeMainActivity::class.java)
        try {
            screen.waitForOverview()
            screen.openVia("Manage", expect = PUMP_MANAGEMENT)
            screen.openVia(PUMP_MANAGEMENT, expect = MedtrumScreens.unpairedMark, exact = true)
            patch(scenario).faultPatch()
            screen.openVia("Change Patch", expect = "select it from the list below")
            screen.click("MT-")

            screen.assertVisibleContains("This patch cannot be activated", COMMAND_TIMEOUT)
            screen.assertVisibleContains("Patch fault")
            screen.clickButton("OK")
            // The dead patch is still on the base: the overview names its fault and offers the change.
            screen.waitForExactOrThrow("Change Patch", COMMAND_TIMEOUT)
            screen.assertVisibleContains("Patch fault")
            scenario.checkLinkClosed()
            scenario.awaitQueueIdle()
            assertWithMessage("alerts").that(alertCards()).isEmpty()
            scenario.checkCard(NotificationId.PATCH_NOT_ACTIVE)

            MedtrumScreens.changePatch(screen, scenario)
            scenario.awaitTrue("the new patch is active", COMMAND_TIMEOUT) { testGraphs.activePlugin.activePump.isInitialized() }
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_MedtrumFault")))
            throw t
        } finally {
            activity.close()
        }
    }

    private fun alertCards() = testGraphs.notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private val device: UiDevice get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private companion object {

        const val PUMP_MANAGEMENT = "Pump"
        const val SILENCE_FOR = "Silence this phone for"
        const val RESET = "Reset alarms"
    }
}

private fun patch(scenario: PumpScenario) = (scenario.control as MedtrumEmulatorPeripheral).pumpSide.emulator

/**
 * The Medtrum patch wizard and overview: activation (BLE scan → connect and fill → prime → attach → activate), a patch
 * change (deactivation, then the activation of a new patch on the same base, with no scan) and the unpair of the base.
 */
object MedtrumScreens : PumpScreens {

    override val unpairedMark = "Patch not activated"
    override val pairedMark = "Unpair"

    override fun pair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia("Change Patch", expect = "select it from the list below")   // overview → BLE_SCAN
        screen.openVia("MT-", expect = "remove the residual air")                  // the base → PREPARE_PATCH_CONNECT
        activate(screen)
    }

    /** From "Connect and Fill" to the overview with an active patch. "Next" shows when the base has answered. */
    private fun activate(screen: ScreenDriver) {
        screen.waitForExactOrThrow("Next", COMMAND_TIMEOUT)
        screen.openVia("Next", expect = "Half-press needle button")                // FILLED → PRIME
        // "Next" starts the prime, and later the activation: each once.
        tapNextOnce(screen)
        screen.assertVisibleContains("Priming Complete", COMMAND_TIMEOUT)          // PRIMING → PRIME_COMPLETE
        screen.waitForExactOrThrow("Next", COMMAND_TIMEOUT)
        screen.openVia("Next", expect = "Remove the safety lock")                  // PRIME_COMPLETE → ATTACH_PATCH
        tapNextOnce(screen)
        screen.assertVisibleContains("New patch activated", COMMAND_TIMEOUT)       // ACTIVATE → ACTIVATE_COMPLETE
        screen.openVia("OK", expect = pairedMark, exact = true)
    }

    /** The page slides in, and its text says "Next" too. So the tap waits until the page stands still, and takes the button. */
    private fun tapNextOnce(screen: ScreenDriver) {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).waitForIdle()
        screen.clickButton("Next")
    }

    /** The user takes the patch off and puts the base on a new one. */
    override fun otherFlows(screen: ScreenDriver, scenario: PumpScenario) {
        val old = patch(scenario).state.patchId
        changePatch(screen, scenario)
        assertThat(patch(scenario).state.patchId).isNotEqualTo(old)
        assertThat(scenario.control.state().suspended).isFalse()
    }

    /** From the overview with an old patch to the overview with a new one. */
    fun changePatch(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia("Change Patch", expect = "Are you sure that you want to deactivate")
        // "Next" asks once more, and "OK" stops the patch.
        screen.openVia("Next", expect = "OK", exact = true)
        screen.clickButton("OK")
        screen.assertVisibleContains("Patch deactivated", COMMAND_TIMEOUT)
        assertThat(scenario.control.state().suspended).isTrue()

        patch(scenario).attachNewPatch()
        screen.openVia("Next", expect = "begin the activation process")            // DEACTIVATION_COMPLETE → PREPARE_PATCH
        screen.openVia("Next", expect = "remove the residual air")                 // → PREPARE_PATCH_CONNECT
        activate(screen)
    }

    override fun unpair(screen: ScreenDriver, scenario: PumpScenario) {
        screen.openVia(pairedMark, expect = "clear the stored pump serial number")
        screen.clickButton("OK")
        screen.waitForExactOrThrow(unpairedMark, COMMAND_TIMEOUT)
    }
}
