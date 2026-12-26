package app.aaps.plugins.source.libre2.emulator

import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.nfc.NfcFailure
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The emulated Libre 2 (`_docs/CGM_DRIVER_ACCEPTANCE.md`, E): its own rules, with a clock the test moves. */
class Libre2EmulatorTest {

    @TempDir lateinit var dir: File

    private var now = 1_800_000_000_000L
    private val minute = Libre2Emulator.MINUTE_MS

    private fun freshEmulator(file: File? = File(dir, "save")) = Libre2Emulator(file) { now }

    /** With a sensor that has run for 3 days, or the saved one. */
    private fun emulator(file: File? = File(dir, "save")) = freshEmulator(file).also { if (!it.restored) it.control.setAgeOfLastReading(0L) }

    private fun Libre2Emulator.pair() = EmulatedLibre2Reader(this).scan(EmulatedLibre2Tag(tagId()), enableStreaming = true, allowActivation = true, nowMillis = now)

    private fun Libre2Emulator.unlockPayload(enableCode: Int, count: Int) =
        checkNotNull(EmulatedLibre2Format.readUnlock(EmulatedLibre2Algorithm(this).streamingUnlockPayload(tagId(), ByteArray(6), enableCode, count)))

    @Test
    fun aScanWithStreamingPairsTheRunningSensor() {
        val emulator = emulator()
        val scan = emulator.pair()

        assertThat(scan.activated).isFalse()
        assertThat(scan.sensorState).isEqualTo(3)
        assertThat(scan.streaming).isNotNull()
        assertThat(emulator.control.state().pairings).isEqualTo(1)
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(emulator.timeOfMinute(0))

        val again = EmulatedLibre2Reader(emulator).scan(EmulatedLibre2Tag(emulator.tagId()), enableStreaming = false, allowActivation = true, nowMillis = now)
        assertThat(again.streaming).isNull()
        assertThat(emulator.control.state().pairings).isEqualTo(1)
    }

    /** As from the box: the scan starts it, and there are no values for an hour. */
    @Test
    fun theFirstSensorIsNewAndWarmsUp() {
        val emulator = freshEmulator()
        val uid = emulator.tagId()
        assertThat(emulator.reachable(uid)).isFalse()

        val scan = emulator.pair()
        assertThat(scan.activated).isTrue()
        assertThat(scan.sensorState).isEqualTo(2)
        val sensor = checkNotNull(emulator.sensorFor(uid))
        now += 59 * minute
        assertThat(emulator.valueAt(sensor, emulator.sensorMinute())).isNull()
        now += minute
        assertThat(emulator.valueAt(sensor, emulator.sensorMinute())).isNotNull()
    }

    @Test
    fun aNewSensorIsNotStartedWithoutConsent() {
        val emulator = emulator()
        emulator.newSensor()
        val scan = EmulatedLibre2Reader(emulator).scan(EmulatedLibre2Tag(emulator.tagId()), enableStreaming = false, allowActivation = false, nowMillis = now)

        assertThat(scan.needsActivation).isTrue()
        assertThat(scan.activated).isFalse()
        assertThat(scan.streaming).isNull()
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(0L)
        assertThat(emulator.control.state().pairings).isEqualTo(0)
    }

    @Test
    fun anotherTagIsNotALibre() {
        assertThrows<NfcFailure.NotLibre> {
            EmulatedLibre2Reader(emulator()).scan(EmulatedLibre2Tag(ByteArray(8)), enableStreaming = true, allowActivation = true, nowMillis = now)
        }
    }

    /** As the decoding of a real sensor: the trend minutes are not given out, and the newest point is some time old. */
    @Test
    fun theScanGivesTheQuarterHours() {
        val emulator = emulator()
        val scan = emulator.pair()
        val result = checkNotNull(EmulatedLibre2Algorithm(emulator).processScan(scan.info, scan.fram, null, now, 0))
        val minuteNow = emulator.sensorMinute()

        assertThat(result.minute).isEqualTo(minuteNow)
        assertThat(result.hasGlucose).isTrue()
        assertThat(Libre2Readings.startMillis(result.start)).isEqualTo(emulator.timeOfMinute(0))
        val minutes = result.history.map { it.minute }
        assertThat(minutes).hasSize(31)
        assertThat(minutes.all { it % 15 == 0 }).isTrue()
        assertThat(minuteNow - minutes.last()).isIn(17..31)
        // The emulator counts each of them as given out.
        assertThat(emulator.control.state().readings).hasSize(minutes.size + 1)
    }

    @Test
    fun theNewestPointComes17MinutesLater() {
        assertThat(Libre2Emulator.historyOfFrame(31)).isEmpty()
        assertThat(Libre2Emulator.historyOfFrame(32)).containsExactly(15)
        assertThat(Libre2Emulator.historyOfFrame(46)).containsExactly(15)
        assertThat(Libre2Emulator.historyOfFrame(47)).containsExactly(30)
        assertThat(Libre2Emulator.historyOfScan(62)).containsExactly(15, 30, 45).inOrder()
    }

    @Test
    fun theLinkNeedsTheEnableCodeAndAHigherCount() {
        val emulator = emulator()
        val code = checkNotNull(emulator.pair().streaming).enableCode
        val uid = emulator.tagId()

        assertThat(emulator.unlock(uid, code + 1, 1)).isFalse()
        assertThat(emulator.unlock(uid, code, 1)).isTrue()
        assertThat(emulator.unlock(uid, code, 1)).isFalse()
        assertThat(emulator.unlock(uid, code, 2)).isTrue()
        assertThat(emulator.control.state().links).isEqualTo(2)
        assertThat(emulator.unlockPayload(code, 3)).isEqualTo(code to 3)

        assertThat(emulator.control.forgetPhone()).isTrue()
        // The link that is up ends, and the next one is refused.
        assertThat(emulator.linkBroken()).isTrue()
        assertThat(emulator.unlock(uid, code, 3)).isFalse()
    }

    @Test
    fun oneFramePerMinuteAndAgainOnRequest() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        val first = checkNotNull(emulator.nextFrame(uid, -1))

        assertThat(emulator.nextFrame(uid, first.minute)).isNull()
        assertThat(emulator.control.readNow()).isTrue()
        assertThat(emulator.nextFrame(uid, first.minute)?.minute).isEqualTo(first.minute)
        now += minute
        assertThat(emulator.nextFrame(uid, first.minute)?.minute).isEqualTo(first.minute + 1)
    }

    @Test
    fun theFrameHasTheValueAndTheNewestQuarterHour() {
        val emulator = emulator()
        val scan = emulator.pair()
        val frame = checkNotNull(emulator.nextFrame(emulator.tagId(), -1))
        val result = checkNotNull(EmulatedLibre2Algorithm(emulator).processStream(scan.uid, scan.info, checkNotNull(frame.bytes), null, now, false))

        assertThat(result.minute).isEqualTo(frame.minute)
        assertThat(result.history.map { it.minute }).containsExactlyElementsIn(Libre2Emulator.historyOfFrame(frame.minute))
        assertThat(result.history).hasSize(1)
        // Another sensor's frame is not this sensor's.
        assertThat(EmulatedLibre2Algorithm(emulator).processStream(ByteArray(8), scan.info, frame.bytes!!, null, now, false)).isNull()
    }

    /** The sensor does not send a lost frame again: AAPS never gets that minute. */
    @Test
    fun aLostFrameIsNotGivenOut() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        val before = checkNotNull(emulator.nextFrame(uid, -1)).minute
        assertThat(emulator.control.loseAnswer(EmulatedCgmRequest.READING)).isTrue()
        assertThat(emulator.control.loseAnswer(EmulatedCgmRequest.HISTORY)).isFalse()

        now += minute
        val lost = checkNotNull(emulator.nextFrame(uid, before))
        assertThat(lost.bytes).isNull()
        now += 2 * minute
        val later = checkNotNull(emulator.nextFrame(uid, lost.minute))
        val given = emulator.control.state().readings.map { it.atMs }
        assertThat(given).contains(emulator.timeOfMinute(later.minute))
        assertThat(given).doesNotContain(emulator.timeOfMinute(lost.minute))
    }

    /** No frame while out of range: those minutes are not given out, unless the history has them later. */
    @Test
    fun outOfRangeSendsNothing() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        assertThat(emulator.control.setOutOfRange(true)).isTrue()
        assertThat(emulator.reachable(uid)).isFalse()
        val given = emulator.control.state().readings.size
        now += 3 * minute
        assertThat(emulator.control.state().readings).hasSize(given)
        emulator.control.setOutOfRange(false)
        assertThat(emulator.reachable(uid)).isTrue()
    }

    /** The link that ends with it is tested in `Libre2EmulatedLinkTest`. */
    @Test
    fun theBluetoothOfThePhoneIsSwitched() {
        val emulator = emulator()
        assertThat(emulator.bluetoothOn).isTrue()
        assertThat(emulator.control.setBluetoothOn(false)).isTrue()
        assertThat(emulator.bluetoothOn).isFalse()
        assertThat(emulator.control.setBluetoothOn(true)).isTrue()
        assertThat(emulator.bluetoothOn).isTrue()
    }

    /** A new sensor has another address, and the one before is off the body. */
    @Test
    fun onlyTheSensorOnTheBodyIsOnTheAir() {
        val emulator = emulator()
        val first = emulator.central.devices.single().device
        assertThat(first.value).isEqualTo(emulator.pair().streaming?.address)
        emulator.newSensor()
        val second = emulator.central.devices.single().device
        assertThat(second).isNotEqualTo(first)
        assertThat(second.value).isEqualTo(emulator.pair().streaming?.address)
    }

    @Test
    fun aBrokenLinkEndsOnce() {
        val emulator = emulator()
        emulator.pair()
        assertThat(emulator.control.breakLinkAt(EmulatedCgmRequest.CALIBRATION)).isFalse()
        assertThat(emulator.control.breakLinkAt(EmulatedCgmRequest.READING)).isTrue()
        assertThat(emulator.nextFrame(emulator.tagId(), -1)?.bytes).isNull()
        assertThat(emulator.linkBroken()).isTrue()
        assertThat(emulator.linkBroken()).isFalse()
    }

    @Test
    fun aProblemGivesBadValuesUntilItIsDropped() {
        val emulator = emulator()
        val scan = emulator.pair()
        val algorithm = EmulatedLibre2Algorithm(emulator)
        fun valueNow() = algorithm.processStream(scan.uid, scan.info, EmulatedLibre2Format.frame(scan.uid, emulator.sensorMinute()), null, now, false)!!

        assertThat(emulator.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)).isTrue()
        now += minute
        assertThat(valueNow().hasGlucose).isFalse()
        assertThat(emulator.control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM)).isTrue()
        now += minute
        assertThat(valueNow().hasGlucose).isTrue()
    }

    @Test
    fun aFailedSensorStaysFailedAndSaysSoInTheScan() {
        val emulator = emulator()
        emulator.pair()
        assertThat(emulator.control.raise(EmulatedCgmAlarm.SENSOR_FAILED)).isTrue()
        assertThat(emulator.control.drop(EmulatedCgmAlarm.SENSOR_FAILED)).isFalse()
        now += minute
        val scan = EmulatedLibre2Reader(emulator).scan(EmulatedLibre2Tag(emulator.tagId()), enableStreaming = false, allowActivation = true, nowMillis = now)
        assertThat(scan.sensorState).isEqualTo(6)
    }

    @Test
    fun theGlucoseCanBeSet() {
        val emulator = emulator()
        val scan = emulator.pair()
        assertThat(emulator.control.setGlucose(45)).isTrue()
        now += minute
        val result = EmulatedLibre2Algorithm(emulator).processStream(scan.uid, scan.info, EmulatedLibre2Format.frame(scan.uid, emulator.sensorMinute()), null, now, false)!!
        assertThat(result.glucose).isEqualTo(45)
    }

    @Test
    fun aNewSensorIsActivatedByTheScanAndWarmsUp() {
        val emulator = emulator()
        val oldUid = emulator.tagId()
        emulator.pair()
        emulator.newSensor()
        assertThat(emulator.tagId()).isNotEqualTo(oldUid)
        assertThat(emulator.reachable(emulator.tagId())).isFalse()

        val scan = emulator.pair()
        assertThat(scan.activated).isTrue()
        assertThat(scan.sensorState).isEqualTo(2)
        assertThat(emulator.timeOfMinute(0) % 1000).isEqualTo(0)
        val result = EmulatedLibre2Algorithm(emulator).processScan(scan.info, scan.fram, null, now, 0)!!
        assertThat(result.hasGlucose).isFalse()
        // The old sensor's readings are still the ones it gave out.
        assertThat(emulator.control.state().pairings).isEqualTo(2)
        assertThat(emulator.control.state().readings).isNotEmpty()
    }

    /** Only a running sensor no phone knows can be moved in time: a paired one keeps its times. */
    @Test
    fun theAgeOfTheLastReadingIsSetBeforeThePairing() {
        val emulator = emulator()
        assertThat(emulator.control.setAgeOfLastReading(30_000L)).isTrue()
        assertThat((now - emulator.timeOfMinute(emulator.sensorMinute())) / 1000).isEqualTo(30)
        emulator.pair()
        assertThat(emulator.control.setAgeOfLastReading(10_000L)).isFalse()
    }

    @Test
    fun aLibre2TakesNoCalibration() {
        val emulator = emulator()
        assertThat(emulator.control.refuseCalibrations(true)).isFalse()
        assertThat(emulator.control.state().calibrations).isEmpty()
    }

    /** E4: every next emulator reads the saved sensor, and counts no pairing or link of before. */
    @Test
    fun aSavedSensorComesBackAtEachStart() {
        val file = File(dir, "save")
        val first = emulator(file)
        first.pair()
        checkNotNull(first.nextFrame(first.tagId(), -1))
        val given = first.control.state().readings
        assertThat(first.control.saveState()).isTrue()

        val second = emulator(file)
        assertThat(second.restored).isTrue()
        assertThat(second.tagId()).isEqualTo(first.tagId())
        assertThat(second.control.state().readings).isEqualTo(given)
        assertThat(second.control.state().pairings).isEqualTo(0)

        val third = emulator(file)
        assertThat(third.restored).isTrue()
        assertThat(third.tagId()).isEqualTo(first.tagId())
    }

    /** Nobody asks for a save when the app is killed: each change is saved by itself. */
    @Test
    fun aChangeIsSavedByItself() {
        assertThat(emulator().restored).isFalse()
        val first = emulator()
        val code = checkNotNull(first.pair().streaming).enableCode
        assertThat(first.unlock(first.tagId(), code, 1)).isTrue()
        first.control.setGlucose(45)
        first.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)
        now += 5 * minute

        val second = emulator()
        // Paired with the same phone, and the count goes on.
        assertThat(second.unlock(second.tagId(), code, 1)).isFalse()
        assertThat(second.unlock(second.tagId(), code, 2)).isTrue()
        val sensor = checkNotNull(second.sensorFor(second.tagId()))
        assertThat(second.valueAt(sensor, second.sensorMinute())).isNull()
        second.control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM)
        now += minute

        val third = emulator()
        assertThat(third.valueAt(checkNotNull(third.sensorFor(third.tagId())), third.sensorMinute())).isEqualTo(45)
    }

    @Test
    fun aNewSensorAndTheOneBeforeComeBack() {
        val first = emulator()
        first.pair()
        first.newSensor()
        first.pair()
        now += 10 * minute

        val second = emulator()
        assertThat(second.tagId()).isEqualTo(first.tagId())
        assertThat(second.sensorMinute()).isEqualTo(10)
        assertThat(second.control.state().readings).isEqualTo(first.control.state().readings)
        assertThat(second.control.state().readings).isNotEmpty()
        // The next one is another sensor again.
        second.newSensor()
        assertThat(second.tagId()).isNotEqualTo(first.tagId())
    }

    @Test
    fun aDamagedFileGivesANewSensor() {
        File(dir, "save").writeText("sensors=2\nnumber=1\n0.uid=zz\n")
        val emulator = emulator()
        assertThat(emulator.restored).isFalse()
        assertThat(emulator.pair().streaming).isNotNull()
    }

    @Test
    fun withoutAFileNothingIsSaved() {
        assertThat(emulator(file = null).control.saveState()).isFalse()
    }
}
