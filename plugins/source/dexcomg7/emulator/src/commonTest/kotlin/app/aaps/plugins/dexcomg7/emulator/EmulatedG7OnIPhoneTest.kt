package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The real driver with the rules of an iPhone, on every platform: a connect without an end, placed at once, and no scan. */
class EmulatedG7OnIPhoneTest {

    private val platform = EmulatedG7Platform(TestPhone(DeviceProfileRegistry.Apple), realClock)
    private val seen = Seen()
    private val driver = G7CgmDriverReal().also { it.attach(platform); it.addWatcher(seen) }

    @AfterTest
    fun stop() = driver.shutdown()

    @Test
    fun `a sensor is paired and read again after it closed the link`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        driver.connect(sensor.address, sensor.code)
        await("the history", seen) { seen.readings.size > 30 }
        await("the end of the link", seen) { !driver.isSessionUp() }
        val newest = seen.readings.maxOf { it.timestampMs }

        // The driver pauses after a good link, longer than the sensor is on the air for one reading
        var lastOffer: TimeSource.Monotonic.ValueTimeMark? = null
        await("the next reading", seen, timeout = 2.minutes) {
            if (lastOffer.let { it == null || it.elapsedNow() > 25.seconds }) {
                sensor.readNow()
                lastOffer = TimeSource.Monotonic.markNow()
            }
            seen.readings.maxOf { it.timestampMs } > newest
        }
    }
}
