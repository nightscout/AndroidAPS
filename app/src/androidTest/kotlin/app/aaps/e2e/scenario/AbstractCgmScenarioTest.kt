package app.aaps.e2e.scenario

import android.os.SystemClock
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.di.ResetGraphRule
import app.aaps.e2e.RetryRule
import app.aaps.testcategories.AppRestart
import app.aaps.testcategories.ShardD
import com.google.common.truth.Truth.assertWithMessage
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import kotlin.time.Duration.Companion.minutes

/**
 * The scenarios every CGM driver with an emulator runs (`_docs/CGM_DRIVER_ACCEPTANCE.md`, section S). A CGM's test class
 * gives its [CgmUnderTest] and can add scenarios of its own; the checks are AAPS rules, the same for every CGM (see
 * [CgmScenario]).
 *
 * [appKilledAndStartedAgain] is a real app restart and needs two instrumentation runs, so a normal run skips it. See its
 * KDoc for how to run it.
 */
@ShardD
abstract class AbstractCgmScenarioTest {

    abstract fun cgmUnderTest(): CgmUnderTest

    // As AbstractPumpScenarioTest: the first run of the restart must end the process, so it is not retried.
    @get:Rule val rules: RuleChain =
        if (AppScenario.killRestartPart() == null) RuleChain.outerRule(RetryRule()).around(ResetGraphRule()) else RuleChain.outerRule(ResetGraphRule())

    // In @Before, not a field initializer: a retry runs on a new graph, see `newRxHelper`.
    protected lateinit var scenario: CgmScenario

    @Before
    fun setUp() {
        scenario = CgmScenario(cgmUnderTest())
    }

    @After
    fun tearDown() {
        scenario.tearDown()
    }

    /** From an app without a sensor to readings that come by themselves, with a calibration. Nothing to alarm about. */
    @Test
    open fun fullRun() {
        scenario.bringUp()
        scenario.checkNothingStored()

        scenario.pair()
        val first = scenario.awaitNewReading()
        // The transmitter had readings before the phone knew it.
        scenario.checkNoGap()
        scenario.checkSensorChanges(1)

        val calibration = first.value.toInt() + CALIBRATION_STEP
        assertWithMessage("refusal of the calibration").that(scenario.calibrate(calibration)).isNull()
        scenario.awaitNewReading()
        scenario.checkCalibrations(listOf(calibration))

        scenario.checkReadings()
        scenario.checkSensorChanges(1)
        scenario.checkNoAlert()
    }

    /** The phone is away while the transmitter takes a reading. Back again, it gets that one from the history. */
    @Test
    open fun outOfRangeAndBackFillsTheGap() =
        missAReading { missing -> check(scenario.control.setOutOfRange(missing)) { "The emulator cannot be out of range" } }

    /** As [outOfRangeAndBackFillsTheGap], but the phone's Bluetooth is off, so every scan and connect of the driver fails. */
    @Test
    open fun bluetoothOffAndOn() =
        missAReading { missing -> check(scenario.control.setBluetoothOn(!missing)) { "The emulator cannot switch Bluetooth off" } }

    /** @param miss with true, the phone gets nothing from the transmitter until it is called with false */
    private fun missAReading(miss: (Boolean) -> Unit) {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoGap()

        miss(true)
        val before = scenario.control.state().readings.size
        scenario.awaitTrue("the transmitter takes a reading the phone does not get", INTERVAL_MS) { scenario.control.state().readings.size > before }
        // Until the transmitter offers that reading no more.
        SystemClock.sleep(OFFER_MS)
        miss(false)

        scenario.awaitNewReading()
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkStillPaired()
    }

    /** The answer to the request for the newest reading is lost, and later the one with the history. The driver asks again. */
    @Test
    open fun aLostAnswerKeepsTheLink() {
        scenario.bringUp()
        check(scenario.control.loseAnswer(EmulatedCgmRequest.READING)) { "The emulator cannot lose an answer" }
        check(scenario.control.loseAnswer(EmulatedCgmRequest.HISTORY)) { "The emulator cannot lose an answer" }
        scenario.pair()

        scenario.awaitNewReading()
        scenario.awaitLinks(1)
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkStillPaired()
    }

    /** The transmitter was reset, and the phone does not know it: the app offers a repair, and the readings go on. */
    @Test
    fun aTransmitterThatForgotThePhoneIsPairedAgain() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoGap()

        check(scenario.control.forgetPhone()) { "The emulator cannot forget the phone" }
        scenario.repairPairing()

        scenario.awaitNewReadingOnRequest()
        scenario.checkReadings()
        // The same sensor, so no new sensor change.
        scenario.checkSensorChanges(1)
        scenario.checkNoAlert()
    }

    @Test
    fun aDriverReloadKeepsTheTransmitter() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoGap()

        scenario.reloadDriver()

        // The first live reading comes to the new driver. It asks for the history again, and stores nothing twice.
        scenario.awaitNewReading()
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkStillPaired()
    }

    @Test
    fun aSourceSwitchedAwayAndBackKeepsTheTransmitter() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoGap()

        scenario.switchAway()
        scenario.switchBack()

        scenario.awaitNewReading()
        scenario.checkNoGap()
        scenario.checkReadings()
        scenario.checkStillPaired()
    }

    /** A failed sensor gives no value again, so the alert lasts until the user starts the next one. */
    @Test
    open fun aFailedSensorAlertsUntilTheNextOne() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoAlert()

        // The first live reading brings it.
        check(scenario.control.raise(EmulatedCgmAlarm.SENSOR_FAILED)) { "The emulator cannot report a failed sensor" }
        scenario.checkAlert()

        scenario.startNewSensor()
        scenario.checkNoAlert()
        scenario.checkSensorChanges(2)
    }

    @Test
    fun aDroppedAlarmIsResolved() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)

        // The first live reading brings it.
        check(scenario.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)) { "The emulator cannot report a problem" }
        scenario.endAlertDelay()
        scenario.checkAlert()

        check(scenario.control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM)) { "The emulator cannot end a problem" }
        scenario.awaitNewReadingOnRequest()
        scenario.checkNoAlert()
    }

    /** With another BG source nobody could end the alerts of this one. */
    @Test
    fun aStopResolvesAllAlarms() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        check(scenario.control.raise(EmulatedCgmAlarm.SENSOR_FAILED)) { "The emulator cannot report a failed sensor" }
        scenario.checkAlert()

        scenario.switchAway()

        scenario.checkNoAlert()
    }

    @Test
    fun aLowGlucoseIsTheCoresAlarm() {
        scenario.bringUp()
        scenario.pair(nextReadingIn = BEFORE_THE_READING)
        scenario.checkNoGap()

        check(scenario.control.setGlucose(LOW)) { "The emulator cannot set the glucose" }
        scenario.awaitNewReading()

        scenario.checkOnlyTheCoreAlarms(BgAlert.URGENT_LOW)
    }

    @Test
    open fun aRefusedCalibrationIsReportedAndKeepsTheLink() {
        scenario.bringUp()
        scenario.pair()
        val first = scenario.awaitNewReading()
        check(scenario.control.refuseCalibrations(true)) { "The emulator cannot refuse a calibration" }

        assertWithMessage("refusal before the transmitter has it").that(scenario.calibrate(first.value.toInt() + CALIBRATION_STEP)).isNull()

        scenario.checkCalibrationRefused()
        // A link of the same pairing. A new reading would take 4 minutes more: a driver drops one that is too close.
        scenario.awaitLinks(1)
        scenario.checkStillPaired()
    }

    /**
     * The transmitter takes a calibration, and the link breaks before it has said so. Sent again, the value would count
     * twice, and it would be older than it says.
     */
    @Test
    open fun aCalibrationWhoseAnswerIsLostIsNotSentAgain() {
        scenario.bringUp()
        scenario.pair()
        val calibration = scenario.awaitNewReading().value.toInt() + CALIBRATION_STEP
        check(scenario.control.breakLinkAt(EmulatedCgmRequest.CALIBRATION)) { "The emulator cannot break the link" }

        assertWithMessage("refusal of the calibration").that(scenario.calibrate(calibration)).isNull()
        scenario.checkCalibrations(listOf(calibration))

        scenario.awaitLinks(2)
        scenario.checkCalibrations(listOf(calibration))
    }

    /**
     * A real app restart. Two instrumentation runs, so the second has a new process with nothing left in memory, as after
     * a kill:
     * ```
     * adb shell am instrument -w -e killRestart 1 -e class <test class>#appKilledAndStartedAgain <runner>
     * adb shell am instrument -w -e killRestart 2 -e class <test class>#appKilledAndStartedAgain <runner>
     * ```
     * Run 1 ends without any cleanup. Run 2 starts the app on the same database and settings, with the transmitter as it
     * was. Without the argument the test is skipped.
     */
    @Test
    @AppRestart
    open fun appKilledAndStartedAgain() {
        val part = AppScenario.killRestartPart()
        assumeTrue("Needs two runs with -e ${AppScenario.KILL_RESTART_ARGUMENT} 1 and 2", part != null)
        if (part == 1) {
            scenario.bringUp(restartable = true)
            // Run 1 ends before the first live reading. After it, run 2 would wait 4 minutes for a new one.
            scenario.pair(nextReadingIn = BEFORE_THE_READING)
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

    private companion object {

        /**
         * Time for a step between the pairing and the first live reading. A scenario that does its step before that reading
         * needs not wait 5 minutes for the next one: a driver drops a reading that is too close to a stored one.
         */
        val BEFORE_THE_READING = 1.5.minutes

        /** Far enough from the sensor's value to be a calibration, near enough for every CGM to take it. */
        const val CALIBRATION_STEP = 10

        /** Below every threshold for an urgent low. */
        const val LOW = 45

        /** A reading interval, with a moment for the test. */
        const val INTERVAL_MS = 320_000L

        /** A transmitter offers one reading for less than this. */
        const val OFFER_MS = 25_000L
    }
}
