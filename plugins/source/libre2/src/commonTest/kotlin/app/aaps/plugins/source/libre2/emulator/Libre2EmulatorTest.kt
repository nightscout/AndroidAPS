package app.aaps.plugins.source.libre2.emulator

import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.nfc.NfcFailure
import app.aaps.plugins.source.libre2.ports.Libre2Files
import app.aaps.plugins.source.libre2.ports.MemoryFiles
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The emulated Libre 2 (`_docs/CGM_DRIVER_ACCEPTANCE.md`, E): its own rules, with a clock the test moves. */
class Libre2EmulatorTest {

    private var now = 1_800_000_000_000L
    private val minute = Libre2Emulator.MINUTE_MS

    private val files = MemoryFiles()

    private fun freshEmulator(files: Libre2Files? = this.files) = Libre2Emulator(files) { now }

    /** With a sensor that has run for 3 days, or the saved one. */
    private fun emulator(files: Libre2Files? = this.files) = freshEmulator(files).also { if (!it.restored) it.control.setAgeOfLastReading(0L) }

    private fun Libre2Emulator.scan(enableStreaming: Boolean, allowActivation: Boolean, tag: ByteArray = tagId()) =
        runBlocking { EmulatedLibre2Reader(this@scan).scan(EmulatedLibre2Tag(tag), enableStreaming, allowActivation, nowMillis = now) }

    private fun Libre2Emulator.pair() = scan(enableStreaming = true, allowActivation = true)

    private fun Libre2Emulator.unlockPayload(enableCode: Int, count: Int) =
        checkNotNull(EmulatedLibre2Format.readUnlock(EmulatedLibre2Algorithm(this).streamingUnlockPayload(tagId(), ByteArray(6), enableCode, count)))

    @Test
    fun aScanWithStreamingPairsTheRunningSensor() {
        val emulator = emulator()
        val scan = emulator.pair()

        assertFalse(scan.activated)
        assertEquals(3, scan.sensorState)
        assertNotNull(scan.streaming)
        assertEquals(1, emulator.control.state().pairings)
        assertEquals(emulator.timeOfMinute(0), emulator.control.state().insertedAtMs)

        val again = emulator.scan(enableStreaming = false, allowActivation = true)
        assertNull(again.streaming)
        assertEquals(1, emulator.control.state().pairings)
    }

    /** As from the box: the scan starts it, and there are no values for an hour. */
    @Test
    fun theFirstSensorIsNewAndWarmsUp() {
        val emulator = freshEmulator()
        val uid = emulator.tagId()
        assertFalse(emulator.reachable(uid))

        val scan = emulator.pair()
        assertTrue(scan.activated)
        assertEquals(2, scan.sensorState)
        val sensor = checkNotNull(emulator.sensorFor(uid))
        now += 59 * minute
        assertNull(emulator.valueAt(sensor, emulator.sensorMinute()))
        now += minute
        assertNotNull(emulator.valueAt(sensor, emulator.sensorMinute()))
    }

    @Test
    fun aNewSensorIsNotStartedWithoutConsent() {
        val emulator = emulator()
        emulator.newSensor()
        val scan = emulator.scan(enableStreaming = false, allowActivation = false)

        assertTrue(scan.needsActivation)
        assertFalse(scan.activated)
        assertNull(scan.streaming)
        assertEquals(0L, emulator.control.state().insertedAtMs)
        assertEquals(0, emulator.control.state().pairings)
    }

    @Test
    fun anotherTagIsNotALibre() {
        assertFailsWith<NfcFailure.NotLibre> {
            emulator().scan(enableStreaming = true, allowActivation = true, tag = ByteArray(8))
        }
    }

    /** As the decoding of a real sensor: the trend minutes are not given out, and the newest point is some time old. */
    @Test
    fun theScanGivesTheQuarterHours() {
        val emulator = emulator()
        val scan = emulator.pair()
        val result = checkNotNull(EmulatedLibre2Algorithm(emulator).processScan(scan.info, scan.fram, null, now, 0))
        val minuteNow = emulator.sensorMinute()

        assertEquals(minuteNow, result.minute)
        assertTrue(result.hasGlucose)
        assertEquals(emulator.timeOfMinute(0), Libre2Readings.startMillis(result.start))
        val minutes = result.history.map { it.minute }
        assertEquals(31, minutes.size)
        assertTrue(minutes.all { it % 15 == 0 })
        assertContains(17..31, minuteNow - minutes.last())
        // The emulator counts each of them as given out.
        assertEquals(minutes.size + 1, emulator.control.state().readings.size)
    }

    @Test
    fun theNewestPointComes17MinutesLater() {
        assertEquals(emptyList(), Libre2Emulator.historyOfFrame(31))
        assertEquals(listOf(15), Libre2Emulator.historyOfFrame(32))
        assertEquals(listOf(15), Libre2Emulator.historyOfFrame(46))
        assertEquals(listOf(30), Libre2Emulator.historyOfFrame(47))
        assertEquals(listOf(15, 30, 45), Libre2Emulator.historyOfScan(62))
    }

    @Test
    fun theLinkNeedsTheEnableCodeAndAHigherCount() {
        val emulator = emulator()
        val code = checkNotNull(emulator.pair().streaming).enableCode
        val uid = emulator.tagId()

        assertFalse(emulator.unlock(uid, code + 1, 1))
        assertTrue(emulator.unlock(uid, code, 1))
        assertFalse(emulator.unlock(uid, code, 1))
        assertTrue(emulator.unlock(uid, code, 2))
        assertEquals(2, emulator.control.state().links)
        assertEquals(code to 3, emulator.unlockPayload(code, 3))

        assertTrue(emulator.control.forgetPhone())
        // The link that is up ends, and the next one is refused.
        assertTrue(emulator.linkBroken())
        assertFalse(emulator.unlock(uid, code, 3))
    }

    @Test
    fun oneFramePerMinuteAndAgainOnRequest() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        val first = checkNotNull(emulator.nextFrame(uid, -1))

        assertNull(emulator.nextFrame(uid, first.minute))
        assertTrue(emulator.control.readNow())
        assertEquals(first.minute, emulator.nextFrame(uid, first.minute)?.minute)
        now += minute
        assertEquals(first.minute + 1, emulator.nextFrame(uid, first.minute)?.minute)
    }

    @Test
    fun theFrameHasTheValueAndTheNewestQuarterHour() {
        val emulator = emulator()
        val scan = emulator.pair()
        val frame = checkNotNull(emulator.nextFrame(emulator.tagId(), -1))
        val result = checkNotNull(EmulatedLibre2Algorithm(emulator).processStream(scan.uid, scan.info, checkNotNull(frame.bytes), null, now, false))

        assertEquals(frame.minute, result.minute)
        assertEquals(Libre2Emulator.historyOfFrame(frame.minute), result.history.map { it.minute })
        assertEquals(1, result.history.size)
        // Another sensor's frame is not this sensor's.
        assertNull(EmulatedLibre2Algorithm(emulator).processStream(ByteArray(8), scan.info, frame.bytes!!, null, now, false))
    }

    /** The sensor does not send a lost frame again: AAPS never gets that minute. */
    @Test
    fun aLostFrameIsNotGivenOut() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        val before = checkNotNull(emulator.nextFrame(uid, -1)).minute
        assertTrue(emulator.control.loseAnswer(EmulatedCgmRequest.READING))
        assertFalse(emulator.control.loseAnswer(EmulatedCgmRequest.HISTORY))

        now += minute
        val lost = checkNotNull(emulator.nextFrame(uid, before))
        assertNull(lost.bytes)
        now += 2 * minute
        val later = checkNotNull(emulator.nextFrame(uid, lost.minute))
        val given = emulator.control.state().readings.map { it.atMs }
        assertContains(given, emulator.timeOfMinute(later.minute))
        assertFalse(emulator.timeOfMinute(lost.minute) in given, "$given")
    }

    /** No frame while out of range: those minutes are not given out, unless the history has them later. */
    @Test
    fun outOfRangeSendsNothing() {
        val emulator = emulator()
        emulator.pair()
        val uid = emulator.tagId()
        assertTrue(emulator.control.setOutOfRange(true))
        assertFalse(emulator.reachable(uid))
        val given = emulator.control.state().readings.size
        now += 3 * minute
        assertEquals(given, emulator.control.state().readings.size)
        emulator.control.setOutOfRange(false)
        assertTrue(emulator.reachable(uid))
    }

    /** The link that ends with it is tested in `Libre2EmulatedLinkTest`. */
    @Test
    fun theBluetoothOfThePhoneIsSwitched() {
        val emulator = emulator()
        assertTrue(emulator.bluetoothOn)
        assertTrue(emulator.control.setBluetoothOn(false))
        assertFalse(emulator.bluetoothOn)
        assertTrue(emulator.control.setBluetoothOn(true))
        assertTrue(emulator.bluetoothOn)
    }

    /** A new sensor has another address, and the one before is off the body. */
    @Test
    fun onlyTheSensorOnTheBodyIsOnTheAir() {
        val emulator = emulator()
        val first = emulator.central.devices.single().device
        assertEquals(emulator.pair().streaming?.address, first.value)
        emulator.newSensor()
        val second = emulator.central.devices.single().device
        assertNotEquals(first, second)
        assertEquals(emulator.pair().streaming?.address, second.value)
    }

    @Test
    fun aBrokenLinkEndsOnce() {
        val emulator = emulator()
        emulator.pair()
        assertFalse(emulator.control.breakLinkAt(EmulatedCgmRequest.CALIBRATION))
        assertTrue(emulator.control.breakLinkAt(EmulatedCgmRequest.READING))
        assertNull(emulator.nextFrame(emulator.tagId(), -1)?.bytes)
        assertTrue(emulator.linkBroken())
        assertFalse(emulator.linkBroken())
    }

    @Test
    fun aProblemGivesBadValuesUntilItIsDropped() {
        val emulator = emulator()
        val scan = emulator.pair()
        val algorithm = EmulatedLibre2Algorithm(emulator)
        fun valueNow() = algorithm.processStream(scan.uid, scan.info, EmulatedLibre2Format.frame(scan.uid, emulator.sensorMinute()), null, now, false)!!

        assertTrue(emulator.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM))
        now += minute
        assertFalse(valueNow().hasGlucose)
        assertTrue(emulator.control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM))
        now += minute
        assertTrue(valueNow().hasGlucose)
    }

    @Test
    fun aFailedSensorStaysFailedAndSaysSoInTheScan() {
        val emulator = emulator()
        emulator.pair()
        assertTrue(emulator.control.raise(EmulatedCgmAlarm.SENSOR_FAILED))
        assertFalse(emulator.control.drop(EmulatedCgmAlarm.SENSOR_FAILED))
        now += minute
        val scan = emulator.scan(enableStreaming = false, allowActivation = true)
        assertEquals(6, scan.sensorState)
    }

    @Test
    fun theGlucoseCanBeSet() {
        val emulator = emulator()
        val scan = emulator.pair()
        assertTrue(emulator.control.setGlucose(45))
        now += minute
        val result = EmulatedLibre2Algorithm(emulator).processStream(scan.uid, scan.info, EmulatedLibre2Format.frame(scan.uid, emulator.sensorMinute()), null, now, false)!!
        assertEquals(45, result.glucose)
    }

    @Test
    fun aNewSensorIsActivatedByTheScanAndWarmsUp() {
        val emulator = emulator()
        val oldUid = emulator.tagId()
        emulator.pair()
        emulator.newSensor()
        assertFalse(emulator.tagId().contentEquals(oldUid))
        assertFalse(emulator.reachable(emulator.tagId()))

        val scan = emulator.pair()
        assertTrue(scan.activated)
        assertEquals(2, scan.sensorState)
        assertEquals(0, emulator.timeOfMinute(0) % 1000)
        val result = EmulatedLibre2Algorithm(emulator).processScan(scan.info, scan.fram, null, now, 0)!!
        assertFalse(result.hasGlucose)
        // The old sensor's readings are still the ones it gave out.
        assertEquals(2, emulator.control.state().pairings)
        assertTrue(emulator.control.state().readings.isNotEmpty())
    }

    /** Only a running sensor no phone knows can be moved in time: a paired one keeps its times. */
    @Test
    fun theAgeOfTheLastReadingIsSetBeforeThePairing() {
        val emulator = emulator()
        assertTrue(emulator.control.setAgeOfLastReading(30_000L))
        assertEquals(30, (now - emulator.timeOfMinute(emulator.sensorMinute())) / 1000)
        emulator.pair()
        assertFalse(emulator.control.setAgeOfLastReading(10_000L))
    }

    @Test
    fun aLibre2TakesNoCalibration() {
        val emulator = emulator()
        assertFalse(emulator.control.refuseCalibrations(true))
        assertEquals(emptyList(), emulator.control.state().calibrations)
    }

    /** E4: every next emulator reads the saved sensor, and counts no pairing or link of before. */
    @Test
    fun aSavedSensorComesBackAtEachStart() {
        val first = emulator()
        first.pair()
        checkNotNull(first.nextFrame(first.tagId(), -1))
        val given = first.control.state().readings
        assertTrue(first.control.saveState())

        val second = emulator()
        assertTrue(second.restored)
        assertContentEquals(first.tagId(), second.tagId())
        assertEquals(given, second.control.state().readings)
        assertEquals(0, second.control.state().pairings)

        val third = emulator()
        assertTrue(third.restored)
        assertContentEquals(first.tagId(), third.tagId())
    }

    /** Nobody asks for a save when the app is killed: each change is saved by itself. */
    @Test
    fun aChangeIsSavedByItself() {
        assertFalse(emulator().restored)
        val first = emulator()
        val code = checkNotNull(first.pair().streaming).enableCode
        assertTrue(first.unlock(first.tagId(), code, 1))
        first.control.setGlucose(45)
        first.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)
        now += 5 * minute

        val second = emulator()
        // Paired with the same phone, and the count goes on.
        assertFalse(second.unlock(second.tagId(), code, 1))
        assertTrue(second.unlock(second.tagId(), code, 2))
        val sensor = checkNotNull(second.sensorFor(second.tagId()))
        assertNull(second.valueAt(sensor, second.sensorMinute()))
        second.control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM)
        now += minute

        val third = emulator()
        assertEquals(45, third.valueAt(checkNotNull(third.sensorFor(third.tagId())), third.sensorMinute()))
    }

    @Test
    fun aNewSensorAndTheOneBeforeComeBack() {
        val first = emulator()
        first.pair()
        first.newSensor()
        first.pair()
        now += 10 * minute

        val second = emulator()
        assertContentEquals(first.tagId(), second.tagId())
        assertEquals(10, second.sensorMinute())
        assertEquals(first.control.state().readings, second.control.state().readings)
        assertTrue(second.control.state().readings.isNotEmpty())
        // The next one is another sensor again.
        second.newSensor()
        assertFalse(second.tagId().contentEquals(first.tagId()))
    }

    @Test
    fun aDamagedFileGivesANewSensor() {
        files.write(Libre2Emulator.SAVE_FILE, "sensors=2\nnumber=1\n0.uid=zz\n".encodeToByteArray())
        val emulator = emulator()
        assertFalse(emulator.restored)
        assertNotNull(emulator.pair().streaming)
    }

    @Test
    fun withoutAFileNothingIsSaved() {
        assertFalse(emulator(files = null).control.saveState())
    }
}
