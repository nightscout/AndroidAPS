package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
        awaitNextReading(sensor)
    }

    /** iOS ends the connect that waits for the sensor. The driver must place it again by itself. */
    @Test
    fun `the readings go on after Bluetooth was off`() {
        val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
        driver.connect(sensor.address, sensor.code)
        await("the history", seen) { seen.readings.size > 30 }
        await("the end of the link", seen) { !driver.isSessionUp() }

        platform.control.setBluetoothOn(false)
        val links = sensor.links
        sleepBlocking(OFF_MS)
        assertEquals(links, sensor.links, "links while Bluetooth is off")
        platform.control.setBluetoothOn(true)

        awaitNextReading(sensor)
        assertEquals(1, sensor.pairings)
    }

    /** The driver pauses after a good link, longer than the sensor is on the air for one reading. */
    private fun awaitNextReading(sensor: G7EmulatedSensor) {
        val newest = seen.readings.maxOf { it.timestampMs }
        var lastOffer: TimeSource.Monotonic.ValueTimeMark? = null
        await("the next reading", seen, timeout = 2.minutes) {
            if (lastOffer.let { it == null || it.elapsedNow() > 25.seconds }) {
                sensor.readNow()
                lastOffer = TimeSource.Monotonic.markNow()
            }
            seen.readings.maxOf { it.timestampMs } > newest
        }
    }

    private companion object {

        const val OFF_MS = 5_000L
    }
}
