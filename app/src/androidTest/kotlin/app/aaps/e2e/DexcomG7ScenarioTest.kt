package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractCgmScenarioTest
import app.aaps.e2e.scenario.CgmScenario
import app.aaps.e2e.scenario.CgmUnderTest
import app.aaps.plugins.dexcomg7.DexcomG7AlertKind
import app.aaps.plugins.dexcomg7.DexcomG7AlertRaiser
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusActions
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusState
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusViewModel
import app.aaps.plugins.dexcomg7.di.DexcomG7Accessors
import app.aaps.plugins.dexcomg7.keys.DexcomG7LongKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.junit.runner.RunWith

/** The CGM scenarios with the emulated Dexcom G7 / ONE+. A sensor is one piece with its transmitter. */
@RunWith(AndroidJUnit4::class)
class DexcomG7ScenarioTest : AbstractCgmScenarioTest() {

    override fun cgmUnderTest(): CgmUnderTest = DexcomG7UnderTest()

    /**
     * A running 10-day sensor says how long it lasts. It closes the link about 3 s after the backfill and does not
     * answer 0x52 after it, so the driver must ask before the backfill.
     */
    @Test
    fun aRunningSensorSaysHowLongItLasts() {
        scenario.bringUp()
        scenario.pair()
        assertThat(awaitSessionLengthSeconds()).isEqualTo(TEN_DAY_SESSION_SECONDS)
    }

    /** A new G7 15-day sensor says how long it lasts while it warms up. Field log of 2026-12-16: it was kept as a 10-day one. */
    @Test
    fun aNew15DaySensorSaysHowLongItLasts() {
        scenario.bringUp()
        scenario.startNewSensor()
        assertThat(awaitSessionLengthSeconds()).isEqualTo(FIFTEEN_DAY_SESSION_SECONDS)
    }

    /** What the sensor in use said about its session (0x52), grace period included, as the status screen has it. */
    private fun awaitSessionLengthSeconds(): Long? {
        var lengthMs: Long? = null
        scenario.withViewModel(DexcomG7StatusViewModel::class.java) { status ->
            lengthMs = runBlocking { withTimeoutOrNull(SESSION_LENGTH_TIMEOUT) { status.input.first { it?.sensor?.sessionLengthMs != null } } }?.sensor?.sessionLengthMs
        }
        return lengthMs?.div(1000L)
    }

    private companion object {

        const val SESSION_LENGTH_TIMEOUT = 90_000L

        /** 10.5 and 15.5 days: the real answers of the two sensors, see the driver's `G7ExtendedVersionRx`. */
        const val TEN_DAY_SESSION_SECONDS = 907_200L
        const val FIFTEEN_DAY_SESSION_SECONDS = 1_339_200L
    }
}

private class DexcomG7UnderTest : CgmUnderTest {

    override val emulatorOption = ExternalOptions.EMULATE_DEXCOM_G7
    override val pluginName = "DexcomG7Plugin"
    override val alertSource = DexcomG7AlertKind.SOURCE

    override fun control(): CgmEmulatorControl =
        checkNotNull((testGraphs.rootGraph as DexcomG7Accessors).dexcomG7Host.emulatorControl) { "The G7 emulator is not active" }

    override fun pair(scenario: CgmScenario) = start(scenario, new = false)

    override fun startNewSensor(scenario: CgmScenario) = start(scenario, new = true)

    /**
     * The start wizard, with the button of an emulated sensor on its code step. It gives the code of the applicator as the
     * camera would: the wizard searches this sensor, and only asks to connect.
     */
    private fun start(scenario: CgmScenario, new: Boolean) =
        scenario.withViewModel(DexcomG7StartViewModel::class.java) { wizard ->
            var name = ""
            scenario.onMain {
                wizard.open(SensorSlot.PRODUCTION)
                // Only with another Dexcom app on the phone.
                if (wizard.state.value?.step == DexcomG7StartViewModel.Step.PREPARE) wizard.next()
                val sensor = wizard.state.value?.emulatedSensors?.singleOrNull { it.isNew == new }
                checkNotNull(sensor) { "the code step offers no emulated sensor with isNew=$new" }
                name = sensor.name
                wizard.scannedCode(sensor.applicatorCode)
            }
            scenario.awaitTrue("the wizard has found the sensor $name") { wizard.state.value?.step == DexcomG7StartViewModel.Step.CHECK }
            scenario.onMain { wizard.connect() }
            // It closes by itself when the sensor has answered.
            scenario.awaitTrue("the sensor $name has answered", ANSWER_TIMEOUT) { wizard.state.value == null }
        }

    override fun repairPairing(scenario: CgmScenario) =
        scenario.withViewModel(DexcomG7StatusViewModel::class.java) { status -> scenario.onMain { status.repairBond() } }

    override fun tellsCalibrationRefused(scenario: CgmScenario): Boolean {
        var refused = false
        scenario.withViewModel(DexcomG7StatusViewModel::class.java) { status ->
            val input = runBlocking { withTimeoutOrNull(STATUS_TIMEOUT) { status.input.first { it != null } } }
            refused = input?.let { DexcomG7StatusState.build(it, status.format, NO_ACTIONS).calibration?.outcome } == DexcomG7Strings.dexcom_g7_calibration_refused
        }
        return refused
    }

    /**
     * [DexcomG7AlertRaiser] waits until the problem is old enough. The time it began is kept in the settings. The driver
     * forgets that time when it takes the start of the session from the sensor, some moments after the pairing: then the
     * time is the one of now again, so it is set back until the alert is there.
     */
    override fun endAlertDelay(scenario: CgmScenario) {
        val preferences = testGraphs.preferences
        scenario.awaitTrue("the driver has seen the problem", READING_TIMEOUT) { preferences.get(DexcomG7LongKey.SensorIssueSince) > 0L }
        scenario.awaitValue(ALERT_TIMEOUT) {
            val oldEnough = System.currentTimeMillis() - DexcomG7AlertRaiser.ISSUE_DELAY_MS
            if (preferences.get(DexcomG7LongKey.SensorIssueSince) > oldEnough) preferences.put(DexcomG7LongKey.SensorIssueSince, oldEnough)
            testGraphs.alerts.active.value.firstOrNull { it.source == alertSource }
        }
    }

    private companion object {

        const val ANSWER_TIMEOUT = 90_000L
        const val READING_TIMEOUT = 420_000L
        const val STATUS_TIMEOUT = 5_000L

        /** The driver checks its alerts about every minute. */
        const val ALERT_TIMEOUT = 180_000L

        val NO_ACTIONS = DexcomG7StatusActions(
            onOpenStart = {}, onOpenPresoak = {}, onChangeCode = {}, onRetry = {}, onShowPresoak = {}, onOpenLog = {}
        )
    }
}
