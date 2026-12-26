package app.aaps.e2e.scenario

import android.content.Context
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * One CGM driver with its emulator, as [CgmScenario] sees it. What differs between CGMs is here: how a sensor is
 * started, and what the user does when the pairing is broken. The rest of a scenario is the same for every CGM.
 *
 * Each step goes the way the user goes, with the screen's own ViewModel.
 */
interface CgmUnderTest {

    /** Selects the emulator. It is read when the app graph is built. */
    val emulatorOption: ExternalOptions

    /** The plugin's class name, as the config builder stores the active BG source. */
    val pluginName: String

    /** The source of the driver's alerts ([app.aaps.core.interfaces.alerts.AlertKind.source]). */
    val alertSource: String

    /** How often the transmitter takes a reading. */
    val readingInterval: Duration get() = 5.minutes

    /**
     * How many readings of the last [history] AAPS has at least, after a pairing: one per [readingInterval] for a
     * transmitter that keeps every reading. One that keeps less in its history says so here.
     */
    fun readingsIn(history: Duration): Int = (history / readingInterval).toInt()

    /** The test hooks of the emulator in the graph now. After an app restart this is a new object for the same transmitter. */
    fun control(): CgmEmulatorControl

    /** Before the app starts: deletes what an emulator saved by itself, so each scenario starts with a new sensor. */
    fun forgetSavedEmulator(context: Context) = Unit

    /** Pairs a transmitter whose sensor runs and has readings. Returns once it has answered. */
    fun pair(scenario: CgmScenario)

    /** The user puts on a new sensor and starts it. It warms up. [control] is about this one from now on. */
    fun startNewSensor(scenario: CgmScenario)

    /** The user tells the app to repair the pairing, if the app offers it now. */
    fun repairPairing(scenario: CgmScenario)

    /** The app tells the user that the transmitter refused the last calibration. */
    fun tellsCalibrationRefused(scenario: CgmScenario): Boolean

    /**
     * A driver can wait before it raises an alert for a problem that often passes by itself. Ends that wait once the driver
     * has seen the problem, and returns when it has raised the alert, or has not in the time it needs.
     */
    fun endAlertDelay(scenario: CgmScenario)
}
