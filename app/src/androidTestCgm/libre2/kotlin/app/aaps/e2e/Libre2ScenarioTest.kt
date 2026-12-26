package app.aaps.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.plugins.source.libre2.Libre2Consent
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.compose.Libre2ViewModel
import app.aaps.plugins.source.libre2.di.Libre2Accessors
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractCgmScenarioTest
import app.aaps.e2e.scenario.AppScenario
import app.aaps.e2e.scenario.CgmScenario
import app.aaps.e2e.scenario.CgmUnderTest
import app.aaps.testcategories.AppRestart
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The CGM scenarios with the emulated FreeStyle Libre 2. The user pairs a sensor with an NFC scan, and scans again to
 * repair the pairing or to start a new sensor.
 *
 * A Libre 2 sends one value each minute, and its history has only a value each 15 minutes. So a minute is "given out" only
 * when a frame or a scan brought it (`Libre2Emulator.givenOut`). Some scenarios are changed for that or for the one storing
 * sensor, see their KDoc.
 */
@RunWith(AndroidJUnit4::class)
class Libre2ScenarioTest : AbstractCgmScenarioTest() {

    override fun cgmUnderTest(): CgmUnderTest = Libre2UnderTest()

    /** As the shared run, without the calibration: a Libre 2 is calibrated in the factory and takes none (B8). */
    @Test
    override fun fullRun() {
        scenario.bringUp()
        scenario.checkNothingStored()

        scenario.pair()
        scenario.awaitNewReading()
        // The sensor had readings before the phone knew it.
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkSensorChanges(1)
        scenario.checkNoAlert()
    }

    /**
     * As the shared test, but run 1 waits for the first frame. A Libre 2 sends a value each minute, so the shared "end
     * before the first live reading" leaves no time for that step. Run 2 waits at most a minute for the next frame.
     */
    @Test
    @AppRestart
    override fun appKilledAndStartedAgain() {
        val part = AppScenario.killRestartPart()
        assumeTrue("Needs two runs with -e ${AppScenario.KILL_RESTART_ARGUMENT} 1 and 2", part != null)
        if (part == 1) {
            scenario.bringUp(restartable = true)
            scenario.pair()
            scenario.awaitNewReading()
            scenario.checkNoGap()
            scenario.saveForKill()
        } else {
            scenario.resumeAfterKill()
            scenario.awaitNewReadingOnRequest()
            scenario.checkReadings()
            scenario.checkSensorChanges(1)
            scenario.checkNoAlert()
            assertWithMessage("pairings after the restart").that(scenario.control.state().pairings).isEqualTo(0)
        }
    }

    /**
     * The phone is away for two minutes. A Libre 2 does not send them again, so the gap stays, and the values go on after
     * it. A quarter hour in a longer gap comes from the history 17 minutes later: `Libre2ManagerStoringTest` has that.
     */
    @Test
    override fun outOfRangeAndBackFillsTheGap() =
        missMinutes { missing -> check(scenario.control.setOutOfRange(missing)) { "The emulator cannot be out of range" } }

    /** As [outOfRangeAndBackFillsTheGap], but the phone's Bluetooth is off. */
    @Test
    override fun bluetoothOffAndOn() =
        missMinutes { missing -> check(scenario.control.setBluetoothOn(!missing)) { "The emulator cannot switch Bluetooth off" } }

    /** @param miss with true, the phone gets nothing from the sensor until it is called with false */
    private fun missMinutes(miss: (Boolean) -> Unit) {
        scenario.bringUp()
        scenario.pair()
        scenario.awaitNewReading()
        scenario.checkNoGap()
        val emulator = Libre2UnderTest.emulator()

        val last = emulator.sensorMinute()
        miss(true)
        scenario.awaitTrue("the sensor measures two minutes the phone does not get", MINUTES_3_MS) { emulator.sensorMinute() >= last + MISSED + 1 }
        miss(false)

        scenario.awaitTrue("frames after the gap", MINUTES_5_MS) { emulator.sensorMinute() >= last + MISSED + AFTER_MINUTES }
        scenario.awaitNewReading()
        val given = scenario.control.state().readings.map { it.atMs }
        assertWithMessage("the second minute of the gap").that(given).doesNotContain(emulator.timeOfMinute(last + MISSED))
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkStillPaired()
    }

    /**
     * One frame is lost on the way. The Libre 2 does not send it again, so AAPS never gets that minute. The link stays up.
     */
    @Test
    override fun aLostAnswerKeepsTheLink() {
        scenario.bringUp()
        scenario.pair()
        scenario.awaitNewReading()
        val emulator = Libre2UnderTest.emulator()
        val links = scenario.control.state().links

        check(scenario.control.loseAnswer(EmulatedCgmRequest.READING)) { "The emulator cannot lose a frame" }
        val lost = emulator.sensorMinute() + 1
        scenario.awaitTrue("frames after the lost one", MINUTES_5_MS) { emulator.sensorMinute() >= lost + 2 }
        scenario.awaitNewReading()

        assertWithMessage("the lost minute").that(scenario.control.state().readings.map { it.atMs }).doesNotContain(emulator.timeOfMinute(lost))
        scenario.checkNoGap()
        scenario.checkReadings()
        assertWithMessage("links").that(scenario.control.state().links).isEqualTo(links)
        scenario.checkStillPaired()
    }

    /**
     * As the shared test, but the sensor change is not recorded at the scan. Only one Libre 2 stores, and a new sensor
     * takes over when it gives values and the old one has stopped (acceptance B5). The new sensor is in its 60 minute
     * warmup and gives no values, and the failed one gave its last good value only minutes ago. So the sensor change of
     * the new sensor comes after its warmup, not here. The alert ends with the scan of the new sensor.
     */
    @Test
    override fun aFailedSensorAlertsUntilTheNextOne() {
        scenario.bringUp()
        scenario.pair()
        scenario.awaitNewReading()
        scenario.checkSensorChanges(1)
        scenario.checkNoAlert()

        // The first live reading brings it.
        check(scenario.control.raise(EmulatedCgmAlarm.SENSOR_FAILED)) { "The emulator cannot report a failed sensor" }
        scenario.checkAlert()

        scenario.startNewSensor()
        scenario.checkNoAlert()
        val emulator = Libre2UnderTest.emulator()
        scenario.awaitTrue("frames of the new sensor in its warmup", MINUTES_3_MS) { emulator.sensorMinute() >= WARMUP_FRAMES }
        assertWithMessage("sensor changes in AAPS while the new sensor warms up").that(sensorChanges()).isEqualTo(1)
        scenario.checkNoAlert()
    }

    private fun sensorChanges(): Int =
        runBlocking { testGraphs.persistenceLayer.getTherapyEventDataFromTime(0L, TE.Type.SENSOR_CHANGE, ascending = true) }.count { it.isValid }

    @Test
    @Ignore("A Libre 2 is calibrated in the factory and takes no calibration (acceptance B8: CalibrationMode.AAPS)")
    override fun aRefusedCalibrationIsReportedAndKeepsTheLink() = Unit

    @Test
    @Ignore("A Libre 2 is calibrated in the factory and takes no calibration (acceptance B8: CalibrationMode.AAPS)")
    override fun aCalibrationWhoseAnswerIsLostIsNotSentAgain() = Unit

    private companion object {

        /** Minutes the phone misses. */
        const val MISSED = 2

        const val AFTER_MINUTES = 3

        /** Frames of the new sensor that AAPS gets before the check: each must not record a sensor change. */
        const val WARMUP_FRAMES = 2

        const val MINUTES_3_MS = 180_000L
        const val MINUTES_5_MS = 300_000L
    }
}

private class Libre2UnderTest : CgmUnderTest {

    override val emulatorOption = ExternalOptions.EMULATE_LIBRE2
    override val pluginName = "Libre2SourcePlugin"
    override val alertSource = Libre2AlertKind.SOURCE
    override val readingInterval: Duration = 1.minutes

    /**
     * The history of a Libre 2 has only the quarter hours, not a value per minute. The first scan gives 31 of them.
     */
    override fun readingsIn(history: Duration): Int = 8

    override fun control(): CgmEmulatorControl = emulator().control

    override fun forgetSavedEmulator(context: Context) {
        File(context.filesDir, Libre2Emulator.SAVE_FILE).delete()
    }

    /** The first scan activates the sensor if it is new, and pairs it. Every value is stored: the reading interval is 1 minute. */
    override fun pair(scenario: CgmScenario) {
        testGraphs.preferences.put(Libre2IntKey.ReadingInterval, 1)
        scan(scenario)
    }

    override fun startNewSensor(scenario: CgmScenario) {
        emulator().newSensor()
        scan(scenario)
    }

    /** The Libre 2 screen tells the user to scan the sensor again. A scan of a sensor that does not stream pairs it again. */
    override fun repairPairing(scenario: CgmScenario) = scan(scenario)

    override fun tellsCalibrationRefused(scenario: CgmScenario): Boolean = false

    /** The driver raises its alert after 3 bad values in a row, with no other wait. `checkAlert` waits for those. */
    override fun endAlertDelay(scenario: CgmScenario) = Unit

    /**
     * The user holds the phone to the sensor on the Libre 2 screen, and the scan ends. With consent, as after the user
     * agreed to start or pair the sensor: the scenarios test what the driver does with the sensor, not that question.
     */
    private fun scan(scenario: CgmScenario) =
        scenario.withViewModel(Libre2ViewModel::class.java) { screen ->
            val id = emulator().tagId()
            scenario.onMain { screen.onTag(EmulatedLibre2Tag(id), Libre2Consent.forTag(id, activate = true, pair = true)) }
            scenario.awaitTrue("the scan has ended", SCAN_TIMEOUT) { !screen.scanning.value }
        }

    companion object {

        fun emulator(): Libre2Emulator =
            checkNotNull((testGraphs.rootGraph as Libre2Accessors).libre2EmulatorHost.emulator) { "The Libre 2 emulator is not active" }

        const val SCAN_TIMEOUT = 30_000L
    }
}
