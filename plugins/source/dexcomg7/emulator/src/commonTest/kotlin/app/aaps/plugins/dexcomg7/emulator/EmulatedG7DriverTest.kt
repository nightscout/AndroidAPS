package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The real driver against the emulated sensors. The driver waits on the real clock, so these tests take real time (the
 * longest one most of a minute, for the pause after a good cycle and the sensor's own closing of the link).
 */
class EmulatedG7DriverTest {

    private val phone = TestPhone()
    private var platform = EmulatedG7Platform(phone, realClock)
    private val drivers = mutableListOf<G7CgmDriverReal>()

    private fun driver(namespace: String? = null): Pair<G7CgmDriverReal, Seen> {
        val seen = Seen()
        val driver = G7CgmDriverReal(storeNamespace = namespace).also { it.attach(platform); it.addWatcher(seen) }
        drivers += driver
        return driver to seen
    }

    @AfterTest
    fun stop() = drivers.forEach { it.shutdown() }

    @Test
    fun `a running sensor is paired and fills the gap and takes a calibration and goes on after an app restart`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        // The reading of now, and the three hours before it.
        await("the history", seen) { seen.readings.size > 30 }
        assertTrue(seen.readings.map { it.mgdl }.all { it in 70.0..170.0 })
        assertTrue(Clock.System.now().toEpochMilliseconds() - seen.readings.maxOf { it.timestampMs } < 60_000)
        assertEquals(16, driver.savedSharedKey()?.size)
        // Asked before the backfill: the sensor closes the link soon after the backfill and does not answer 0x52 after
        // it. Field log of 2026-12-16: a 15-day sensor was shown as a 10-day one.
        assertEquals(G7SensorKind.RUNNING.sessionSeconds.toLong(), driver.sensorStore()!!.loadSensorInfo()!!.sessionLengthSeconds)

        assertTrue(driver.offerCalibration(glucoseMgdl = 130, bloodAtMs = Clock.System.now().toEpochMilliseconds()))
        // On a slow computer the link ends before the calibration is sent, or before its answer is read. The next link
        // brings it, and the driver can miss the first one while it pauses, so the sensor offers one again and again.
        var lastOffer: TimeSource.Monotonic.ValueTimeMark? = null
        await("the calibration", seen, timeout = 3.minutes) {
            if (!driver.isSessionUp() && lastOffer.let { it == null || it.elapsedNow() > 25.seconds }) {
                sensor.readNow()
                lastOffer = TimeSource.Monotonic.markNow()
            }
            driver.lastCalibrationOutcome() is G7CalibrationOutcome.Accepted
        }
        assertEquals(listOf(130), sensor.calibrations)

        driver.shutdown()
        platform = EmulatedG7Platform(phone, realClock)
        val (restarted, seenAfter) = driver()
        assertTrue(restarted.resumeStoredSession())
        platform.sensors.all.first { it.address == sensor.address }.readNow()
        await("a reading after the restart", seenAfter) { seenAfter.readings.isNotEmpty() }
    }

    @Test
    fun `Bluetooth off in the middle of a link costs no pairing and no history`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)
        await("a link", seen) { driver.savedSharedKey() != null }

        platform.control.setBluetoothOn(false)
        await("the end of the link", seen) { !driver.isSessionUp() }
        platform.control.setBluetoothOn(true)

        var lastOffer: TimeSource.Monotonic.ValueTimeMark? = null
        await("the history", seen, timeout = 3.minutes) {
            if (lastOffer.let { it == null || it.elapsedNow() > 25.seconds }) {
                sensor.readNow()
                lastOffer = TimeSource.Monotonic.markNow()
            }
            seen.readings.size > 30
        }
        assertEquals(1, sensor.pairings)
    }

    /** The 0x52 request comes before the backfill, so a sensor that does not answer it must not cost the backfill. */
    @Test
    fun `a sensor that does not answer 0x52 still gives its history`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        sensor.ignoresSensorInfo = true
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the history", seen) { seen.readings.size > 30 }
        assertNull(driver.sensorStore()!!.loadSensorInfo())
    }

    /** During the warm-up there is no backfill and the link stays open: that is the time to ask. */
    @Test
    fun `a new 15-day sensor says how long it lasts while it warms up`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.NEW)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the session length", seen) { driver.sensorStore()?.loadSensorInfo() != null }
        val info = driver.sensorStore()!!.loadSensorInfo()!!
        assertEquals(G7SensorKind.NEW.sessionSeconds.toLong(), info.sessionLengthSeconds)
        assertEquals(G7SensorKind.NEW.warmupSeconds, info.warmupSeconds)
        assertTrue(seen.readings.isEmpty())
        // On the screen at once, not with the next message five minutes later.
        await("the end of the warm-up", seen, timeout = 10.seconds) { warmsUpFor(seen) > 55.minutes }
    }

    /** How long the sensor still warms up, by the last thing the driver said about it. */
    private fun warmsUpFor(seen: Seen): Duration =
        ((seen.phases.last().endsAtEpochMs ?: 0L) - Clock.System.now().toEpochMilliseconds()).milliseconds

    /** A sensor that does not answer 0x52 and still warms up after 45 minutes can only be a 15-day sensor. */
    @Test
    fun `a sensor that does not answer 0x52 and warms up for long is kept as a 15-day sensor`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.NEW)
        sensor.ignoresSensorInfo = true
        sensor.ageOfLastReadingMs = 49.minutes.inWholeMilliseconds
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the session length", seen) { driver.sensorStore()?.loadSensorInfo() != null }
        assertEquals(G7SensorKind.NEW.sessionSeconds.toLong(), driver.sensorStore()!!.loadSensorInfo()!!.sessionLengthSeconds)
        await("the end of the warm-up", seen, timeout = 10.seconds) { warmsUpFor(seen) > 5.minutes }
    }

    @Test
    fun `a new sensor and a running one are read at the same time`() {
        val running = platform.sensors.unpaired(G7SensorKind.RUNNING)
        val new = platform.sensors.unpaired(G7SensorKind.NEW)
        val (production, productionSeen) = driver()
        val (staging, stagingSeen) = driver(G7CgmDrivers.STAGING_NAMESPACE)

        production.connect(running.address, running.code)
        staging.connect(new.address, new.code)

        await("the sensor in use", productionSeen) { productionSeen.readings.isNotEmpty() }
        await("the pre-soak", stagingSeen) { stagingSeen.phases.any { it.phase == G7WarmupState.Phase.WARMING && it.endsAtEpochMs != null } }
        assertTrue(stagingSeen.readings.isEmpty())
        val warmsUpMs = stagingSeen.phases.last { it.endsAtEpochMs != null }.endsAtEpochMs!! - Clock.System.now().toEpochMilliseconds()
        assertTrue(warmsUpMs > 24.minutes.inWholeMilliseconds)
        assertEquals(listOf("DX021001", "DX021002", "DX022001", "DX022002", "DX023001"), platform.sensors.all.map { it.name }.sorted())
    }

    @Test
    fun `an expired sensor is paired and reported as failed`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.EXPIRED)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the failed state", seen) { seen.phases.any { it.phase == G7WarmupState.Phase.FAILED && it.message?.contains("SensorFailed7") == true } }
        assertTrue(sensor.paired)
        assertTrue(seen.readings.isEmpty())
    }
}
