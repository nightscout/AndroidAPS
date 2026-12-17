package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm

/**
 * Everything the driver needs from the phone it is running on.
 *
 * This used to be an Android `Context` handed to `G7CgmDriver.setContext`. A `Context` is four
 * different favours rolled into one - a private key-value file, an LE scanner, a GATT stack and a
 * wake lock - and only the first of those means anything on a second platform. So the favours are
 * named here instead, and each platform answers the four it can answer.
 *
 * The driver asks for these once, in [G7CgmDriver.attach], and keeps the platform for as long
 * as it lives: a session is rebuilt on every reconnect and needs a fresh GATT client each time.
 *
 * ⚠️ Nothing here may return something that pretends to work. A platform that cannot honour one of
 * these says so - [cpuLease] returns a lease that hands back null, and a GATT client refuses the
 * calls it cannot make. A CGM that quietly reports nothing is read by the dosing engine as "no
 * glucose", which is not the same as a reading.
 */
interface G7Platform {

    /**
     * The private key-value file named [fileName], for one sensor slot.
     *
     * @param fileName from `G7SensorStore.prefsFileName`, which already carries the slot
     *   namespace. The platform only has to find or make a file of that name.
     */
    fun sensorPrefs(fileName: String): G7SensorPrefs

    /** The LE scanner for [slot], ranking what it hears against [hint]. */
    fun scanner(hint: G7StoredSession?, slot: String): G7BleScanner

    /** A fresh GATT client for one connection attempt, honouring the quirks in [profile]. */
    fun gattClient(profile: OemDeviceProfile): G7GattClient

    /** Keeps the processor awake while [slot] connects and authenticates. */
    fun cpuLease(slot: String): G7CpuLease

    /**
     * Wakes the processor for [slot] at a set time, or null on a platform that has no such thing.
     * Null is an honest answer: the driver then waits in a way that needs no wake-up.
     */
    fun wakeAlarm(slot: String): G7WakeAlarm? = null
}
