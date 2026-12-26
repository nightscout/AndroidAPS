package app.aaps.e2e

import android.Manifest
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.aaps.ComposeMainActivity
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.di.EmulatedOptions
import app.aaps.di.ResetGraphRule
import app.aaps.di.testGraphs
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * Emulated Dexcom G7 sensors through the start wizard, on the plugin's screen: one in use and a new one as the pre-soak
 * next to it, and a wrong code. Then what AAPS stored, and what the overview shows. Real Bluetooth is never used, see
 * [ExternalOptions.EMULATE_DEXCOM_G7]. English only.
 *
 * The switch to the pre-soak is not here: it needs six readings, and a sensor takes one every five minutes.
 */
@RunWith(AndroidJUnit4::class)
class DexcomG7UiTest {

    @get:Rule val rules: RuleChain = RuleChain.outerRule(RetryRule()).around(ResetGraphRule())

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val screen get() = ScreenDriver(device)
    private val g7: PluginBase get() = testGraphs.pluginStore.plugins.first { it is DexcomG7Plugin }

    @Before
    fun setUp() {
        clearAppSettings(instrumentation.targetContext)
        EmulatedOptions.enabled = setOf(ExternalOptions.EMULATE_DEXCOM_G7)
        listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.POST_NOTIFICATIONS).forEach {
            val _ = runCatching { instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, it) }
        }
        device.executeShellCommand("settings put global heads_up_notifications_enabled 0")
        testGraphs.preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
        testGraphs.preferences.put(StringKey.GeneralUnits, "mg/dl")
        testGraphs.preferences.put(BooleanKey.GeneralSimpleMode, false)
        testGraphs.pluginStore.plugins = testGraphs.allPlugins(testGraphs.aapsLogger)
        testGraphs.configBuilder.initialize()
        testGraphs.configBuilder.performPluginSwitch(g7, true, PluginType.BGSOURCE)
        testGraphs.config.initCompleted()
    }

    @After
    fun tearDown() {
        val _ = runCatching { runBlocking { g7.setPluginEnabledAwaiting(PluginType.BGSOURCE, false) } }
        EmulatedOptions.enabled = emptySet()
        clearAppSettings(instrumentation.targetContext)
    }

    @Test
    fun aSensorInUseAndAPreSoakAreShownOnTheOverview() = withScreenOnError {
        onThePluginScreen {
            startSensor(kind = "Main sensor", name = "DX022001", code = "2001", button = "Connect as main sensor")
            await("a reading is stored") { lastReadingAgeMs() < RECENT_MS }
            // The sensor says it is 3 days old, so that is the sensor change, and not the time of the tap.
            await("the sensor change is stored") { sensorAge() != null }
            assertThat((sensorAge()!! - 3.days).absoluteValue).isLessThan(1.hours)

            waitForTheTabs()
            startEmulatedSensor(kind = "Pre-soak", sensor = "Emulated new sensor DX021001", button = "Connect as pre-soak")
            // The wizard closes by itself when the sensor has answered, and the tab of the pre-soak is under it.
            swipeTo("Cancel pre-soak")
        }

        ActivityScenario.launch(ComposeMainActivity::class.java).use {
            screen.waitForOverview()
            screen.openVia("Expand", expect = "Pre-soak sensor")
            // The state and the count are a line under the name, which is below the bottom bar on a small screen.
            swipeTo("Readings: 0")
            screen.waitForExactOrThrow("Warming up")
        }
        // The readings of the pre-soak never go to the loop, and its start is no sensor change.
        assertThat((sensorAge()!! - 3.days).absoluteValue).isLessThan(1.hours)
    }

    /** The sensor refuses a wrong code. The user reads why, and gives the same sensor another one. */
    @Test
    fun aWrongCodeIsSaidAndCanBeChanged() = withScreenOnError {
        onThePluginScreen {
            startSensor(kind = "Main sensor", name = "DX021001", code = "9999", button = "Connect as main sensor")
            check(screen.waitForVisible("The sensor refused this phone", ScreenDriver.COMMAND_TIMEOUT)) { "the refusal is not shown" }
            screen.clickButton("Change code")
            screen.waitForExactOrThrow("New code for DX021001")
            screen.typeIntoTheField("1001")
            screen.clickButton("Next")
            // The sensor is known, so it is not searched again.
            screen.waitForExactOrThrow("Check and connect")
            screen.clickButton("Connect as main sensor")
            waitForTheTabs()
        }
    }

    /** The plugin's screen, opened with the CGM entry of the Manage sheet. */
    private fun onThePluginScreen(test: () -> Unit) {
        ActivityScenario.launch(ComposeMainActivity::class.java).use {
            screen.waitForOverview()
            screen.openVia("Manage", expect = "CGM")
            screen.openVia("CGM", expect = "Readings", exact = true)
            test()
        }
    }

    private fun waitForTheTabs() = screen.waitForExactOrThrow("Readings", ScreenDriver.COMMAND_TIMEOUT)

    private fun openTheCodeStep(kind: String) {
        swipeTo("Start new sensor")
        screen.clickButton("Start new sensor")
        screen.waitForExactOrThrow("Which sensor do you start?")
        screen.click(kind)
        screen.waitForExactOrThrow("Sensor code")
    }

    /** With a typed code: the user picks the sensor from the list. */
    private fun startSensor(kind: String, name: String, code: String, button: String) {
        openTheCodeStep(kind)
        screen.typeIntoTheField(code)
        screen.clickButton("Next")
        swipeTo(name)
        // A tap on a list that still moves only stops it, so again until a sensor is picked.
        val picked = By.text("Check and connect")
        repeat(TAPS) { if (!device.hasObject(picked)) screen.click(name).also { device.wait(Until.hasObject(picked), PICK_WAIT_MS) } }
        screen.clickButton(button)
    }

    /** With the button of an emulated sensor on the code step. It acts as a scanned applicator: the wizard finds the sensor itself. */
    private fun startEmulatedSensor(kind: String, sensor: String, button: String) {
        openTheCodeStep(kind)
        swipeTo(sensor)
        screen.clickButton(sensor)
        screen.waitForExactOrThrow("Check and connect", ScreenDriver.COMMAND_TIMEOUT)
        screen.clickButton(button)
    }

    /** Down the screen in small steps. On the CI emulators' small screen [ScreenDriver] turns back before the last sensor. */
    private fun swipeTo(text: String) {
        repeat(SWIPES) {
            if (screen.waitForExact(text, SWIPE_WAIT_MS)) return
            device.swipe(device.displayWidth / 2, device.displayHeight * 6 / 10, device.displayWidth / 2, device.displayHeight * 4 / 10, SWIPE_STEPS)
        }
        error("$text is not on the screen")
    }

    private fun lastReadingAgeMs(): Long =
        runBlocking { testGraphs.persistenceLayer.getLastGlucoseValue() }?.let { System.currentTimeMillis() - it.timestamp } ?: Long.MAX_VALUE

    private fun sensorAge() =
        runBlocking { testGraphs.persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE) }?.let { (System.currentTimeMillis() - it.timestamp).milliseconds }

    private fun await(what: String, reached: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ScreenDriver.COMMAND_TIMEOUT
        while (!reached()) {
            check(SystemClock.uptimeMillis() < end) { "Timeout waiting for: $what" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private fun withScreenOnError(test: () -> Unit) =
        try {
            test()
        } catch (t: Throwable) {
            t.addSuppressed(IllegalStateException("On the screen: " + screen.logScreen("E2E_DexcomG7")))
            throw t
        }

    private companion object {

        const val RECENT_MS = 60_000L
        const val POLL_MS = 200L
        const val SWIPES = 10
        const val SWIPE_WAIT_MS = 1_500L
        const val SWIPE_STEPS = 20
        const val TAPS = 5
        const val PICK_WAIT_MS = 2_000L
    }
}
