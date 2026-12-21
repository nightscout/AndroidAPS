package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The real driver against the emulated sensors. The driver waits on the real clock, so these tests take real time (the
 * longest one most of a minute, for the pause after a good cycle and the sensor's own closing of the link).
 */
class EmulatedG7DriverTest {

    private val phone = TestPhone()
    private var platform = EmulatedG7Platform(phone, realClock)
    private val drivers = mutableListOf<G7CgmDriverReal>()

    private class Seen : G7GlucoseWatcher {

        val readings = CopyOnWriteArrayList<G7GlucoseSample>()
        val phases = CopyOnWriteArrayList<G7WarmupState>()
        val errors = CopyOnWriteArrayList<String>()
        override fun onWarmup(state: G7WarmupState) = Unit.also { phases += state }
        override fun onGlucose(sample: G7GlucoseSample) = Unit.also { readings += sample }
        override fun onSession(up: Boolean, reason: String?) = Unit
        override fun onError(message: String, fatal: Boolean) = Unit.also { errors += message }
    }

    private fun driver(namespace: String? = null): Pair<G7CgmDriverReal, Seen> {
        val seen = Seen()
        val driver = G7CgmDriverReal(storeNamespace = namespace).also { it.attach(platform); it.addWatcher(seen) }
        drivers += driver
        return driver to seen
    }

    private fun await(what: String, seen: Seen, timeout: Duration = 40.seconds, reached: () -> Boolean) {
        val end = System.nanoTime() + timeout.inWholeNanoseconds
        while (!reached()) {
            assertWithMessage("$what. errors=${seen.errors} phases=${seen.phases.map { it.phase to it.message }}")
                .that(System.nanoTime() < end).isTrue()
            Thread.sleep(50)
        }
    }

    @AfterEach
    fun stop() = drivers.forEach { it.shutdown() }

    @Test
    fun `a running sensor is paired, fills the gap, takes a calibration and goes on after an app restart`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        // The reading of now, and the three hours before it.
        await("the history", seen) { seen.readings.size > 30 }
        assertThat(seen.readings.map { it.mgdl }.all { it in 70.0..170.0 }).isTrue()
        assertThat(System.currentTimeMillis() - seen.readings.maxOf { it.timestampMs }).isLessThan(60_000)
        assertThat(driver.savedSharedKey()).hasLength(16)
        // Asked before the backfill: the sensor closes the link soon after the backfill and does not answer 0x52 after
        // it. Field log of 2026-12-16: a 15-day sensor was shown as a 10-day one.
        assertThat(driver.sensorStore()!!.loadSensorInfo()!!.sessionLengthSeconds).isEqualTo(G7SensorKind.RUNNING.sessionSeconds.toLong())

        assertThat(driver.offerCalibration(glucoseMgdl = 130, bloodAtMs = System.currentTimeMillis())).isTrue()
        // On a slow computer the link ends before the calibration is sent, or before its answer is read. The next link
        // brings it, and the driver can miss the first one while it pauses, so the sensor offers one again and again.
        var nextOfferNs = 0L
        await("the calibration", seen, timeout = 3.minutes) {
            if (!driver.isSessionUp() && System.nanoTime() > nextOfferNs) {
                sensor.readNow()
                nextOfferNs = System.nanoTime() + 25.seconds.inWholeNanoseconds
            }
            driver.lastCalibrationOutcome() is G7CalibrationOutcome.Accepted
        }
        assertThat(sensor.calibrations).containsExactly(130)

        driver.shutdown()
        platform = EmulatedG7Platform(phone, realClock)
        val (restarted, seenAfter) = driver()
        assertThat(restarted.resumeStoredSession()).isTrue()
        platform.sensors.all.first { it.address == sensor.address }.readNow()
        await("a reading after the restart", seenAfter) { seenAfter.readings.isNotEmpty() }
    }

    /** The 0x52 request comes before the backfill, so a sensor that does not answer it must not cost the backfill. */
    @Test
    fun `a sensor that does not answer 0x52 still gives its history`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        sensor.ignoresSensorInfo = true
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the history", seen) { seen.readings.size > 30 }
        assertThat(driver.sensorStore()!!.loadSensorInfo()).isNull()
    }

    /** During the warm-up there is no backfill and the link stays open: that is the time to ask. */
    @Test
    fun `a new 15-day sensor says how long it lasts while it warms up`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.NEW)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the session length", seen) { driver.sensorStore()?.loadSensorInfo() != null }
        val info = driver.sensorStore()!!.loadSensorInfo()!!
        assertThat(info.sessionLengthSeconds).isEqualTo(G7SensorKind.NEW.sessionSeconds.toLong())
        assertThat(info.warmupSeconds).isEqualTo(G7SensorKind.NEW.warmupSeconds)
        assertThat(seen.readings).isEmpty()
    }

    /** A sensor that does not answer 0x52 and still warms up after 45 minutes can only be a 15-day sensor. */
    @Test
    fun `a sensor that does not answer 0x52 and warms up for long is kept as a 15-day sensor`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.NEW)
        sensor.ignoresSensorInfo = true
        sensor.ageOfLastReadingMs = 49.minutes.inWholeMilliseconds
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the session length", seen) { driver.sensorStore()?.loadSensorInfo() != null }
        assertThat(driver.sensorStore()!!.loadSensorInfo()!!.sessionLengthSeconds).isEqualTo(G7SensorKind.NEW.sessionSeconds.toLong())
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
        assertThat(stagingSeen.readings).isEmpty()
        val warmsUpMs = stagingSeen.phases.last { it.endsAtEpochMs != null }.endsAtEpochMs!! - System.currentTimeMillis()
        assertThat(warmsUpMs).isGreaterThan(24.minutes.inWholeMilliseconds)
        assertThat(platform.sensors.all.map { it.name }).containsExactly("DX021001", "DX021002", "DX022001", "DX022002", "DX023001")
    }

    @Test
    fun `an expired sensor is paired and reported as failed`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.EXPIRED)
        val (driver, seen) = driver()
        driver.connect(sensor.address, sensor.code)

        await("the failed state", seen) { seen.phases.any { it.phase == G7WarmupState.Phase.FAILED && it.message?.contains("SensorFailed7") == true } }
        assertThat(sensor.paired).isTrue()
        assertThat(seen.readings).isEmpty()
    }
}
