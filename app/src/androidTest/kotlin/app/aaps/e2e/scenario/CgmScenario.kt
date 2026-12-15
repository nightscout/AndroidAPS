package app.aaps.e2e.scenario

import android.os.SystemClock
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.core.interfaces.source.emulator.EmulatedReading
import app.aaps.core.keys.BooleanComposedKey
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.di.testGraphs
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Runs one CGM through what happens to a user, and after each step compares what AAPS stored with what the emulated
 * transmitter gave out. No screen is used: the screens have their own tests.
 *
 * The checks are the same for every CGM, because they are AAPS rules, not driver details:
 * - a stored reading is one the transmitter took, with its value and its time, and it is stored once ([checkReadings])
 * - a gap is filled from the history of the transmitter ([checkNoGap])
 * - each sensor has one sensor change, at the time it was inserted ([checkSensorChanges])
 * - a calibration reaches the transmitter once ([checkCalibrations])
 *
 * The clock is the real one (acceptance E3). A test that cannot wait for the next reading asks the emulator for one.
 */
class CgmScenario(private val cgm: CgmUnderTest) : AppScenario() {

    val control: CgmEmulatorControl get() = cgm.control()

    /** Whether this CGM takes a calibration, see [CgmUnderTest.takesCalibrations]. */
    val takesCalibrations: Boolean get() = cgm.takesCalibrations

    private val plugin: PluginBase get() = testGraphs.pluginStore.plugins.first { it.javaClass.simpleName == cgm.pluginName }

    /** A skipped test never started the app, so there is no driver to stop. */
    private var appStarted = false

    // ---- Start and restart ------------------------------------------------------------------

    /**
     * A configured app with this CGM as the active BG source, as a user has it before the first sensor.
     * @param restartable the database is a file, so run 2 of an app restart finds it, see [saveForKill]
     */
    fun bringUp(restartable: Boolean = false) {
        startFresh(cgm.emulatorOption, restartable)
        val preferences = testGraphs.preferences
        preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
        preferences.put(StringKey.GeneralUnits, "mg/dl")
        preferences.put(BooleanKey.GeneralSimpleMode, false)
        preferences.put(BooleanComposedKey.ConfigBuilderEnabled, "BGSOURCE_${cgm.pluginName}", value = true)
        startApp()
    }

    private fun startApp() {
        startPlugins()
        // The app start does this too. The scenario checks which alarms a reading raises.
        testGraphs.bgAlarms.start()
        awaitActive()
        appStarted = true
    }

    private fun awaitActive() =
        awaitTrue("${cgm.pluginName} is the active BG source and runs") { testGraphs.activePlugin.activeBgSource === plugin && plugin.isEnabled() }

    /** The driver stopped and started again, as a settings import does it. It must know its transmitter then. */
    fun reloadDriver() {
        runBlocking { plugin.setPluginEnabledAwaiting(PluginType.BGSOURCE, false) }
        awaitServicesStopped(plugin)
        runBlocking { plugin.setPluginEnabledAwaiting(PluginType.BGSOURCE, true) }
        awaitActive()
    }

    /** The user selects another BG source in the config builder. The driver of this one is stopped. */
    fun switchAway() {
        val other = testGraphs.pluginStore.plugins.first { it.javaClass.simpleName == OTHER_SOURCE }
        testGraphs.configBuilder.performPluginSwitch(other, true, PluginType.BGSOURCE)
        awaitTrue("$OTHER_SOURCE is the active BG source") { testGraphs.activePlugin.activeBgSource === other && !plugin.isEnabled() }
        awaitServicesStopped(plugin)
    }

    /** The user selects this BG source again. */
    fun switchBack() {
        testGraphs.configBuilder.performPluginSwitch(plugin, true, PluginType.BGSOURCE)
        awaitActive()
    }

    /** Run 1 of an app restart: the test ends without any cleanup, as a killed app. The process ends with it. */
    fun saveForKill() {
        check(control.saveState()) { "${cgm.pluginName}: its emulator cannot save what it holds" }
        killed = true
    }

    /**
     * Run 2 of an app restart, in a new process: the app starts on the database and settings of run 1. The time between
     * the runs passed for the transmitter too, as for a real one.
     */
    fun resumeAfterKill() {
        startAgain(cgm.emulatorOption)
        startApp()
    }

    fun tearDown() {
        if (killed) return
        cancelWorkers()
        if (appStarted) {
            runCatching { runBlocking { plugin.setPluginEnabledAwaiting(PluginType.BGSOURCE, false) } }
            awaitServicesStopped(plugin)
        }
        cleanUp()
    }

    // ---- Steps ------------------------------------------------------------------------------

    /**
     * Pairs a transmitter whose sensor runs. Its next reading comes [nextReadingIn] later: half a minute, or more for a
     * scenario that has a step to do before that reading.
     */
    fun pair(nextReadingIn: Duration = NEXT_READING_IN) {
        val age = (cgm.readingInterval - nextReadingIn).coerceAtLeast(Duration.ZERO)
        check(control.setAgeOfLastReading(age.inWholeMilliseconds)) { "The emulator cannot set the age of its last reading" }
        cgm.pair(this)
        assertWithMessage("pairings").that(control.state().pairings).isEqualTo(1)
    }

    fun startNewSensor() = cgm.startNewSensor(this)

    /** Waits for a reading newer than all that AAPS has stored. The transmitter takes it in its own time. */
    fun awaitNewReading(): GV = awaitNewReading { }

    /**
     * Waits for a newer reading as [awaitNewReading], and asks the transmitter for one again and again. A driver can miss
     * one, as it rests after a link or listens only at times.
     */
    fun awaitNewReadingOnRequest(): GV = awaitNewReading { control.readNow() }

    private fun awaitNewReading(ask: () -> Unit): GV {
        val newest = storedReadings().lastOrNull()?.timestamp ?: 0L
        var reading: GV? = null
        repeatUntil("a reading newer than the stored ones", ask) {
            reading = storedReadings().lastOrNull()?.takeIf { it.timestamp > newest }
            reading != null
        }
        return checkNotNull(reading)
    }

    /** Waits for [condition], and runs [action] before each try. A try lasts as long as a transmitter offers a reading. */
    private fun repeatUntil(what: String, action: () -> Unit, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + READING_TIMEOUT
        while (!condition()) {
            check(SystemClock.uptimeMillis() < end) { "Timeout after $READING_TIMEOUT ms waiting for: $what" }
            action()
            awaitValue(TRY_MS) { condition().takeIf { it } }
        }
    }

    /** The driver has had [count] links more than now. The transmitter takes readings for it. */
    fun awaitLinks(count: Int) {
        val wanted = control.state().links + count
        repeatUntil("$count more links", { control.readNow() }) { control.state().links >= wanted }
    }

    /** The user repairs the pairing as soon as the app offers it, and the transmitter is paired again. */
    fun repairPairing() {
        val wanted = control.state().pairings + 1
        repeatUntil("the transmitter is paired again", { control.readNow(); cgm.repairPairing(this) }) { control.state().pairings >= wanted }
    }

    /**
     * A calibration with [mgdl], the way the dialog does it: the master checks it, and the user confirms.
     * @return why it was refused, or null
     */
    fun calibrate(mgdl: Int): String? {
        val executor = testGraphs.rootGraph.masterActionExecutor
        return runBlocking {
            when (val prepared = executor.prepareBatch(listOf(BatchAction.Calibration(mgdl.toDouble())))) {
                is MasterActionExecutor.PrepareResult.Preview  -> {
                    var refusal: String? = null
                    executor.confirm(prepared.bolusId, Sources.CalibrationDialog, onError = { refusal = it.comment })
                    refusal
                }

                is MasterActionExecutor.PrepareResult.Error    -> prepared.message
                is MasterActionExecutor.PrepareResult.NoAction -> "nothing to do"
            }
        }
    }

    fun endAlertDelay() = cgm.endAlertDelay(this)

    // ---- Checks -----------------------------------------------------------------------------

    /** The readings AAPS has, oldest first: those of the scenario, and what the transmitter had from before it. */
    private fun storedReadings(): List<GV> = runBlocking {
        testGraphs.persistenceLayer.getBgReadingsDataFromTime(maxOf(0L, startedAt - 24.hours.inWholeMilliseconds), ascending = true)
    }.filter { it.isValid }

    private fun matches(stored: GV, given: EmulatedReading): Boolean = abs(stored.timestamp - given.atMs) <= TIME_TOLERANCE_MS

    /** Each reading AAPS stored is one the transmitter took, with the same value, and none is stored twice. */
    fun checkReadings() {
        val given = control.state().readings
        val stored = storedReadings()
        assertWithMessage("readings in AAPS").that(stored).isNotEmpty()
        val taken = stored.map { gv ->
            // An AssertionError, not checkNotNull: a wrong result, which RetryRule must not retry.
            val reading = given.firstOrNull { matches(gv, it) } ?: throw AssertionError("AAPS has a reading the transmitter did not take: $gv")
            assertWithMessage("value of the reading at ${gv.timestamp}").that(gv.value).isEqualTo(reading.mgdl.toDouble())
            reading.atMs
        }
        assertWithMessage("readings stored, each once").that(taken).containsNoDuplicates()
    }

    /**
     * AAPS has every reading the transmitter gave out in the last hours. Also those AAPS got no link for: the transmitter
     * gives them again from its history. What a transmitter gives out is its emulator's `EmulatedCgmState.readings`:
     * each reading for one that keeps them all (G7), the quarter hours and the last minutes for one that keeps less
     * (Libre 2).
     */
    fun checkNoGap() {
        val from = System.currentTimeMillis() - HISTORY.inWholeMilliseconds
        fun newest(): Long = storedReadings().lastOrNull()?.timestamp ?: 0L
        fun given(): List<EmulatedReading> = control.state().readings.filter { it.atMs in from..newest() }
        fun missing(): List<EmulatedReading> {
            val stored = storedReadings()
            return given().filter { given -> stored.none { matches(it, given) } }
        }
        // Right after a pairing the history is still coming, and what came so far has no gap.
        awaitValue(STEP_TIMEOUT) { (missing().isEmpty() && given().size >= MIN_GIVEN).takeIf { it } }
        assertWithMessage("readings of the transmitter that AAPS does not have").that(missing()).isEmpty()
        assertWithMessage("readings of the last hours in AAPS").that(given().size).isAtLeast(MIN_GIVEN)
    }

    /** AAPS has no reading and no sensor change: nothing was started yet. */
    fun checkNothingStored() {
        assertWithMessage("readings before the first sensor").that(storedReadings()).isEmpty()
        assertWithMessage("sensor changes before the first sensor").that(sensorChanges()).isEmpty()
    }

    /** AAPS has one sensor change for each of the [count] sensors so far, and the last is at the time the sensor was inserted. */
    fun checkSensorChanges(count: Int) {
        awaitValue(STEP_TIMEOUT) { (sensorChanges().size >= count).takeIf { it } }
        val changes = sensorChanges()
        assertWithMessage("sensor changes in AAPS").that(changes).hasSize(count)
        assertWithMessage("time of the last sensor change").that(changes.last().timestamp.toDouble())
            .isWithin(INSERTION_TOLERANCE_MS.toDouble()).of(control.state().insertedAtMs.toDouble())
    }

    private fun sensorChanges(): List<TE> = therapyEvents(TE.Type.SENSOR_CHANGE)

    private fun therapyEvents(type: TE.Type): List<TE> =
        runBlocking { testGraphs.persistenceLayer.getTherapyEventDataFromTime(0L, type, ascending = true) }.filter { it.isValid }

    /** The transmitter took [values], each once and no other, and AAPS has a BG check for each value the user entered. */
    fun checkCalibrations(values: List<Int>, entered: List<Int> = values) {
        awaitValue(READING_TIMEOUT) { (control.state().calibrations.size >= values.size).takeIf { it } }
        assertWithMessage("calibrations the transmitter took").that(control.state().calibrations).isEqualTo(values)
        assertWithMessage("BG checks in AAPS").that(therapyEvents(TE.Type.FINGER_STICK_BG_VALUE).map { it.glucose }).isEqualTo(entered.map { it.toDouble() })
    }

    fun checkCalibrationRefused() {
        awaitTrue("the app tells that the calibration was refused", READING_TIMEOUT) { cgm.tellsCalibrationRefused(this) }
        assertWithMessage("calibrations the transmitter took").that(control.state().calibrations).isEmpty()
    }

    /** The driver raises an alert the user hears. It comes with the next link, or with the next check of the driver. */
    fun checkAlert() {
        awaitValue(READING_TIMEOUT) { driverAlerts().isNotEmpty().takeIf { it } }
        assertWithMessage("alerts of the driver").that(driverAlerts()).hasSize(1)
        assertWithMessage("the alert affects dosing").that(driverAlerts().single().kind.isProtected).isTrue()
    }

    /** The readings go on over the pairing of the start: no second pairing, no new sensor, nothing to alarm about. */
    fun checkStillPaired() {
        assertWithMessage("pairings").that(control.state().pairings).isEqualTo(1)
        checkSensorChanges(1)
        checkNoAlert()
    }

    fun checkNoAlert() {
        awaitValue(READING_TIMEOUT) { driverAlerts().isEmpty().takeIf { it } }
        assertWithMessage("alerts of the driver").that(driverAlerts()).isEmpty()
    }

    private fun driverAlerts(): List<Alert> = testGraphs.alerts.active.value.filter { it.source == cgm.alertSource }

    /** The one alert there is comes from the BG alarms of AAPS. */
    fun checkOnlyTheCoreAlarms(kind: BgAlert) {
        awaitValue(READING_TIMEOUT) { (kind in activeAlerts()).takeIf { it } }
        assertWithMessage("alerts after the reading").that(activeAlerts()).containsExactly(kind)
    }

    private companion object {

        /** Any other source. This one does nothing without a Nightscout server. */
        const val OTHER_SOURCE = "NSClientSourcePlugin"

        /** The history of every transmitter so far has more than this in the last [HISTORY] (Libre 2: 10 quarter hours). */
        const val MIN_GIVEN = 8

        /** Time enough for the pairing to end, and no more: the test waits for it. */
        val NEXT_READING_IN = 0.5.minutes

        /** Less than the shortest history a transmitter gives. */
        val HISTORY = 2.5.hours

        /** A transmitter tells the age of a reading in seconds, and the message needs a moment. */
        const val TIME_TOLERANCE_MS = 5_000L

        const val INSERTION_TOLERANCE_MS = 60_000L

        /** One reading interval, with room for a missed one. */
        const val READING_TIMEOUT = 420_000L

        /** Longer than a driver rests after a link, and than a transmitter offers one reading. */
        const val TRY_MS = 25_000L
    }
}
