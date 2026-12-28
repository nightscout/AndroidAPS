package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CompetingApps
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore

/**
 * Everything [DexcomG7Plugin] needs from the phone it runs on.
 *
 * The plugin keeps the sensor slots, the pre-soak rules, the promotion gates and the ingest path.
 * What needs an Android `Context` is asked here: the driver registry, the Bluetooth permission,
 * where the driver log is read from and the foreground service. Each of those is named one by one, the same way
 * `G7Platform` names what the driver needs, so the plugin never has to know what a `Context` is and the tests can
 * replace the host with a fake.
 *
 * ⚠️ Nothing here may answer with something that pretends to work. A CGM plugin that is switched on
 * and quietly never produces a reading is read by the dosing engine as "no glucose", which is not
 * the same thing as a reading.
 */
interface DexcomG7Host {

    /**
     * Give [driver] what it needs from this phone, before anything else is asked of it.
     *
     * This is `G7CgmDriver.attach` with the platform filled in by the host: a key-value file,
     * an LE scanner, a GATT stack and a wake lock.
     */
    fun attachPlatform(driver: G7CgmDriver)

    /**
     * The private key-value store of one sensor slot: its identity, its pairing code, its key and
     * the marks that let a restart pick the sensor up again.
     *
     * @param namespace null for the slot that feeds the loop, [stagingNamespace] for the pre-soak.
     */
    fun slotStore(namespace: String?): G7SensorStore

    /** The certificate parts a new sensor asks for. One store for both sensor slots. */
    fun pairingCertsStore(): G7PairingCertsStore

    /** How often each sensor has refused us. One store for both sensor slots. */
    fun refusalStore(): G7AuthRefusalStore

    /** Key-value file namespace of the pre-soak slot, so both slots keep their own identity. */
    val stagingNamespace: String

    /** The driver feeding the loop. */
    fun productionDriver(): G7CgmDriver

    /** The second, independent driver for a pre-soak sensor. */
    fun stagingDriver(): G7CgmDriver

    /**
     * The driver feeding the loop if it was already built, else null. Unlike [productionDriver] this
     * never builds one, so a stop does not make a driver only to shut it down.
     */
    fun existingProductionDriver(): G7CgmDriver?

    /** The pre-soak driver if it was already built, else null. See [existingProductionDriver]. */
    fun existingStagingDriver(): G7CgmDriver?

    /** The driver feeding the loop, with [watcher] attached. */
    fun attachProductionDriver(watcher: G7GlucoseWatcher): G7CgmDriver

    /**
     * Hand the pre-soak driver the production role, keeping its live link.
     *
     * @return the driver that has just been retired, for the caller to shut down, or null when
     *   there was no pre-soak driver to promote.
     */
    fun promoteStagingInstance(): G7CgmDriver?

    /**
     * Ask for, or give back, the privilege that keeps a Bluetooth session alive in the background: on Android
     * the `connectedDevice` foreground service. iOS has none and wakes the app by itself.
     */
    fun setSessionServiceWanted(wanted: Boolean)

    /**
     * How direct-to-watch messages reach a watch, or null when this host has no watch link.
     *
     * Null by default, so a host without a watch link (a test host) does not offer the feature at
     * all, rather than offering it and doing nothing. Android answers with the Wear OS data layer.
     */
    fun watchTransport(rxBus: RxBus): DexcomG7WatchTransport? = null

    /**
     * A scanner for the start wizard to drive itself, separate from the driver's own.
     *
     * The wizard lists what is in range so the user can pick their sensor, which is a
     * different job from the driver's pre-connect wait for one known MAC.
     */
    fun screenScanner(): G7BleScanner

    /**
     * Tells which other apps are installed, for the start wizard's warning about apps that fight
     * with us for the sensor (see [G7CompetingApps]).
     *
     * Null on a phone that cannot tell: then the warning is absent, never a "none found" it does
     * not know.
     */
    val installedApps: G7InstalledApps?

    /**
     * False when the phone's Bluetooth is switched off.
     *
     * The driver cannot tell a radio that is off from a sensor that is silent, so after some minutes
     * it suspects a wrong sensor. The screens ask here first and say "Bluetooth is off" then.
     * True by default: a host that cannot tell must not hide the driver's own message.
     */
    fun bluetoothOn(): Boolean = true

    /** The test hooks of the emulated sensors, or null: the sensors are real. */
    val emulatorControl: CgmEmulatorControl? get() = null

    /**
     * An emulated sensor that no phone has paired with yet.
     *
     * @param isNew it was just applied and warms up first. Else it has run for days and has readings at once.
     * @param applicatorCode what the camera would read from its applicator: the code and the serial number
     */
    data class EmulatedSensor(val name: String, val isNew: Boolean, val applicatorCode: String)

    /**
     * The emulated sensors that can be started, one of each kind, in place of an applicator to scan. Empty when the
     * sensors are real.
     */
    fun emulatedSensors(): List<EmulatedSensor> = emptyList()

    /** False when the user has to allow Bluetooth before a sensor can be searched for. */
    fun bluetoothAllowed(): Boolean = true

    /**
     * What the log screen shows.
     *
     * @param lines the driver lines, oldest first.
     * @param note one sentence that says where the lines come from and how long they are kept.
     */
    data class DriverLog(val lines: List<String>, val note: TextRef)

    /** Reads the newest driver lines. A host that reads a file does so off the main thread itself. */
    suspend fun driverLog(): DriverLog

    /** Hands the log text to another app, for the share button of the log screen. */
    fun shareLog(text: String)
}
