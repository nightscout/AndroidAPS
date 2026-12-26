package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7CentralScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanLimit
import app.aaps.plugins.dexcomg7.driver.session.G7BleSessionCyclePolicy
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm

/**
 * Everything the driver needs from the phone it is running on.
 *
 * The driver gets it once, in [G7CgmDriver.attach], and keeps it as long as it lives: a session is rebuilt on every
 * reconnect and needs a new [gattClient] each time.
 *
 * ⚠️ Nothing here may return something that pretends to work. A platform that cannot do one of these says so:
 * [cpuLease] returns a lease that hands back null. A CGM that quietly reports nothing is read by the dosing engine as
 * "no glucose", which is not the same as a reading.
 */
interface G7Platform {

    /**
     * The private key-value file named [fileName], for one sensor slot.
     *
     * @param fileName from `G7SensorStore.prefsFileName`, which already carries the slot
     *   namespace. The platform only has to find or make a file of that name.
     */
    fun sensorPrefs(fileName: String): G7SensorPrefs

    /** The phone's Bluetooth, or the emulated sensors. */
    val central: BleCentral

    /** The waits that suit this phone. A watch does not ask, it has its own. */
    fun phoneProfile(): OemDeviceProfile = DeviceProfileRegistry.resolve()

    /** The system's limit on scan starts, or null where there is none. */
    val scanLimit: G7ScanLimit? get() = null

    /** The status of a link that the sensor closed itself: 19 on Android, also in the emulator, and 7 on iOS. */
    val sensorClosedStatus: Int get() = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED

    /** What else the phone's radio does now (a car kit, a headset), for the log line of a lost link. */
    fun radioNote(): String = ""

    /** The scanner for [slot], ranking what it hears against [hint]. */
    fun scanner(hint: G7StoredSession?, slot: String): G7BleScanner = G7CentralScanner(central, hint, slot, scanLimit)

    /** A new client for one session, with the waits of [profile]. */
    fun gattClient(profile: OemDeviceProfile): G7GattClient = G7CentralGattClient(central, profile, ::radioNote)

    /** Keeps the processor awake while [slot] connects and authenticates. */
    fun cpuLease(slot: String): G7CpuLease

    /**
     * Wakes the processor for [slot] at a set time, or null on a platform that has no such thing.
     * Null is an honest answer: the driver then waits in a way that needs no wake-up.
     */
    fun wakeAlarm(slot: String): G7WakeAlarm? = null
}
