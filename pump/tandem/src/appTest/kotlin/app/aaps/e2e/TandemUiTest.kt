package app.aaps.e2e

import app.aaps.e2e.ScreenDriver.Companion.COMMAND_TIMEOUT
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.e2e.ui.AbstractPumpUiTest
import app.aaps.e2e.ui.PumpScreens
import app.aaps.pump.tandem.emulator.TandemEmulatorTransport
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlin.math.abs

/** The Tandem Mobi screens, see [AbstractPumpUiTest]. */
class TandemUiTest : AbstractPumpUiTest() {

    override fun pumpUnderTest(): PumpUnderTest = TandemPumpUnderTest()
    override fun screens(): PumpScreens = TandemScreens
}

/**
 * The Tandem Mobi screens: the pump history with a record read from the pump, the stop and start of the insulin, the
 * sound configuration saved to the pump, the system Back on each screen, and the removal of the pump in the wizard.
 *
 * The pairing is not done through the wizard (a written exception, U1): its scan and pairing are pumpX2's own Bluetooth
 * code, which the emulator does not replace. The pump is paired as in the scenarios, by [TandemPumpUnderTest].
 *
 * The Actions screen holds the queue while it is open, and the driver reads the pump when it is closed.
 */
object TandemScreens : PumpScreens {

    /** The status banner while no pump is connected. */
    override val unpairedMark = "Unknown pump state (initial connection not yet established)"

    /** A row the overview shows only once the pump state is known. */
    override val pairedMark = "Reservoir"

    override fun pair(screen: ScreenDriver, scenario: PumpScenario) {
        scenario.pair()
        // A bolus given on the pump itself, for the history screen to read from the pump.
        if (!scenario.control.bolusOnPump(HISTORY_BOLUS)) throw AssertionError("The emulator gave no bolus on the pump")
        scenario.awaitTrue("the bolus on the pump ended", COMMAND_TIMEOUT) { !scenario.control.state().bolusRunning }
        screen.waitForExactOrThrow(pairedMark, COMMAND_TIMEOUT)
        this.scenario = scenario
    }

    private lateinit var scenario: PumpScenario

    /**
     * Refresh, then Data → Pump History shows the bolus given on the pump; Back leads to Data, and the base test's Back
     * to the overview. A read that the driver starts by itself (after the pump's bolus event, for example) can disable
     * Refresh just before the tap, which then does nothing: so it taps again if the bolus is not there.
     */
    override fun visitHistory(screen: ScreenDriver): Boolean {
        repeat(REFRESH_ATTEMPTS) { attempt ->
            scenario.awaitQueueIdle(COMMAND_TIMEOUT)
            // Refresh reads the whole pump again, its history too.
            awaitEnabled("Refresh")
            screen.click("Refresh")
            Thread.sleep(QUEUE_SETTLE_MS)
            scenario.awaitQueueIdle(COMMAND_TIMEOUT)

            openFromOverview(screen, "Data", expect = "Pump History")
            screen.click("Pump History")
            if (screen.waitForVisible(HISTORY_BOLUS_SHOWN)) {
                screen.pressBack()
                // A text of the Data screen only: "Pump History" is also the history screen's title.
                if (!screen.waitForVisible(DATA_SCREEN_SHOWN)) throw AssertionError("System Back on the pump history did not lead to the Data screen")
                return true
            }
            if (attempt == REFRESH_ATTEMPTS - 1) throw AssertionError("The pump history never showed the bolus given on the pump")
            // The system Back, not the toolbar arrows: the arrow of the closed history screen can still be found on Data,
            // and a tap on it fails.
            screen.pressBack()
            screen.waitForVisibleOrThrow(DATA_SCREEN_SHOWN)
            screen.pressBack()
            screen.waitForExactOrThrow(pairedMark)
        }
        return true
    }

    /** Actions → Stop Insulin, confirmed on its screen; then the system Back on Actions leads to the overview. */
    override fun suspend(screen: ScreenDriver): Boolean {
        openFromOverview(screen, "Actions", expect = "Stop Insulin")
        screen.openVia("Stop Insulin", expect = "Suspend all insulin deliveries?")
        screen.clickButton("Stop insulin")
        // The screen goes back to Actions once the pump stopped.
        screen.waitForExactOrThrow("Start Insulin", COMMAND_TIMEOUT)
        backToOverview(screen, "Actions")
        return true
    }

    override fun resume(screen: ScreenDriver) {
        openFromOverview(screen, "Actions", expect = "Start Insulin")
        screen.openVia("Start Insulin", expect = "Resume all insulin deliveries?")
        screen.clickButton("Resume insulin")
        screen.waitForExactOrThrow("Stop Insulin", COMMAND_TIMEOUT)
        backToOverview(screen, "Actions")
    }

    /**
     * Actions → Pump Info and back, then Actions → Sound Configuration: the general sound set to vibrate and saved, checked
     * on the emulator. The system Back on each sub-screen leads to Actions, and on Actions to the overview.
     */
    override fun otherFlows(screen: ScreenDriver, scenario: PumpScenario) {
        val pump = (scenario.control as TandemEmulatorTransport).pumpState

        openFromOverview(screen, "Actions", expect = "Sound Configuration")
        screen.openVia("Pump Info", expect = "Pump Model")
        backToActions(screen, "Pump Info")

        screen.openVia("Sound Configuration", expect = SOUND_FIRST_SHOWN)
        // The rows can still move just after the screen opens, between the search for the label and the one for the values.
        val generalValue = scenario.awaitValue(COMMAND_TIMEOUT) { generalSound() }
            ?: throw AssertionError("The General row shows no $SOUND_FIRST_SHOWN")
        generalValue.click()
        screen.click(VIBRATE_SHOWN)
        screen.clickButton("Save")
        scenario.awaitTrue("the pump's general sound is vibrate", COMMAND_TIMEOUT) { pump.soundGeneral == VIBRATE }
        if (pump.soundQuickBolus != AUDIO_HIGH || pump.soundAlarm != AUDIO_HIGH)
            throw AssertionError("The save changed other sounds: quick bolus ${pump.soundQuickBolus}, alarm ${pump.soundAlarm}")
        backToActions(screen, "Sound Configuration")

        backToOverview(screen, "Actions")
    }

    /**
     * The value on the line of the "General" label, or null when there is none now. Every row shows "AUDIO HIGH", and a
     * Compose Row is no node of its own (the texts' parent is the whole list), so the place on the screen decides.
     */
    private fun generalSound(): UiObject2? {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val label = device.findObject(By.text("General"))?.visibleBounds ?: return null
        return device.findObjects(By.text(SOUND_FIRST_SHOWN))
            .minByOrNull { abs(it.visibleBounds.centerY() - label.centerY()) }
            ?.takeIf { abs(it.visibleBounds.centerY() - label.centerY()) < label.height() }
    }

    /** "Pair Pump" on a paired pump asks first, then removes it; the wizard then starts a new pairing, which is left. */
    override fun unpair(screen: ScreenDriver, scenario: PumpScenario) {
        awaitEnabled("Pair Pump")
        screen.clickButton("Pair Pump")
        screen.waitForVisibleOrThrow("Pump Already Configured")
        screen.clickButton("Continue")
        screen.waitForVisibleOrThrow("Pair Your Tandem Mobi Pump", COMMAND_TIMEOUT)
        screen.pressBack()
    }

    private fun openFromOverview(screen: ScreenDriver, button: String, expect: String) {
        awaitEnabled(button)
        screen.openVia(button, expect)
    }

    /**
     * The overview disables its buttons while the queue has the link, also the 5 s it keeps the link after its last
     * command. A tap in that time does nothing.
     */
    private fun awaitEnabled(button: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val enabled = By.clickable(true).enabled(true).hasDescendant(By.text(button), BUTTON_TEXT_DEPTH)
        if (device.wait(Until.hasObject(enabled), COMMAND_TIMEOUT) != true) throw AssertionError("The button '$button' of the overview was never enabled")
    }

    private fun backToActions(screen: ScreenDriver, from: String) {
        screen.pressBack()
        if (!screen.waitForVisible("Sound Configuration")) throw AssertionError("System Back on $from did not lead to the Actions screen")
    }

    private fun backToOverview(screen: ScreenDriver, from: String) {
        screen.pressBack()
        if (!screen.waitForExact(pairedMark)) throw AssertionError("System Back on $from did not lead to the pump overview")
    }

    private const val HISTORY_BOLUS = 0.5

    /** The history row of a bolus: the pumpX2 record's name without "HistoryLog". */
    private const val HISTORY_BOLUS_SHOWN = "BolusCompleted"

    /** The sounds as the screen shows them: pumpX2's `AnnunciationEnum` names with spaces. */
    private const val SOUND_FIRST_SHOWN = "AUDIO HIGH"
    private const val VIBRATE_SHOWN = "VIBRATE"

    /** pumpX2's `AnnunciationEnum` ids. */
    private const val AUDIO_HIGH = 0
    private const val VIBRATE = 3

    /** Refresh queues its status read from a coroutine: wait a moment, or the queue is idle before it. */
    private const val QUEUE_SETTLE_MS = 1_000L
    private const val BUTTON_TEXT_DEPTH = 3
    private const val REFRESH_ATTEMPTS = 3
    private const val DATA_SCREEN_SHOWN = "Pump History stored in database"
}
