package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A phone with files and no Bluetooth: nothing may ask it for a radio when the sensors are emulated. */
internal class TestPhone(private val profile: OemDeviceProfile = DeviceProfileRegistry.GenericFallback) : G7Platform {

    private val lock = AapsLock()

    /** The files by name. They stay when the app starts again, as on a real phone. */
    val files = mutableMapOf<String, MemoryPrefs>()

    override fun sensorPrefs(fileName: String): G7SensorPrefs = lock.withLock { files.getOrPut(fileName) { MemoryPrefs() } }

    override val central: BleCentral get() = error("the real Bluetooth was asked for")

    override fun phoneProfile(): OemDeviceProfile = profile

    override fun cpuLease(slot: String): G7CpuLease = object : G7CpuLease {
        override fun hold(maxMillis: Long): G7CpuLease.Hold? = null
    }
}

internal class MemoryPrefs : G7SensorPrefs {

    private val lock = AapsLock()
    private val values = mutableMapOf<String, Any>()

    private fun get(key: String): Any? = lock.withLock { values[key] }

    override fun getString(key: String): String? = get(key) as? String
    override fun getLong(key: String, defaultValue: Long): Long = get(key) as? Long ?: defaultValue
    override fun getInt(key: String, defaultValue: Int): Int = get(key) as? Int ?: defaultValue
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = get(key) as? Boolean ?: defaultValue
    override fun contains(key: String): Boolean = get(key) != null

    override fun edit(block: G7SensorPrefs.Editor.() -> Unit) = lock.withLock { editor.block() }

    private val editor = object : G7SensorPrefs.Editor {
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = put(key, null)
        override fun clear() = values.clear()

        private fun put(key: String, value: Any?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }
}

/** A clock that stands still until a test moves it, so no test has to wait for the sensor's times. */
internal class TestClock(@Volatile var nowMs: Long = 1_797_000_000_000L) {

    val clock = G7EmulatorClock(elapsedMs = { nowMs }, nowMs = { nowMs })
}

/** The phone's clocks. `SystemClock` gives 0 in a unit test. */
internal val realClock = TimeSource.Monotonic.markNow().let { start -> G7EmulatorClock(elapsedMs = { start.elapsedNow().inWholeMilliseconds }) }

/** The driver's own client, without its pauses for real hardware, and with a short wait for a sensor that sleeps. */
internal fun EmulatedG7Platform.testClient(): G7GattClient =
    G7CentralGattClient(central, DeviceProfileRegistry.GenericFallback.copy(connectTimeoutMs = 2_000, autoConnectTimeoutMs = 10_000), pause = {})

/** The end of a link reaches the phone a moment after the sensor ends it. */
internal fun G7GattClient.awaitLinkEnd() {
    val start = TimeSource.Monotonic.markNow()
    while (isConnected() && start.elapsedNow() < 5.seconds) sleepBlocking(5)
}
