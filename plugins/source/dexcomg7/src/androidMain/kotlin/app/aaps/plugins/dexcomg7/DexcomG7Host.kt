package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CompetingApps
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState

/**
 * Everything [DexcomG7Plugin] needs from the phone it runs on.
 *
 * The plugin keeps the sensor slots, the pre-soak rules, the promotion gates and the ingest path.
 * What needs an Android `Context` is asked here: the driver registry, how the start screen is
 * opened, where the driver log is read from, the foreground service and the status-bar
 * notification. Each of those is named one by one, the same way `G7Platform` names what the driver needs, so the plugin never has to
 * know what a `Context` is and the tests can replace the host with a fake.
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
     * Ask for, or give back, the privilege that keeps a Bluetooth session alive in the background:
     * the `connectedDevice` foreground service.
     */
    fun setSessionServiceWanted(wanted: Boolean)

    /** Show the live warm-up / reconnect state where the user can see it. */
    fun showWarmup(state: G7WarmupState)

    /** Take the warm-up display down. */
    fun cancelWarmupNotification()

    /** Tell the user about a problem that happened while they were not looking. */
    fun alert(message: String)

    /**
     * Show that the loop runs only on the watch's readings since [sinceMs], or take it down (null).
     * A silent notice, shown again at screen on, see [DexcomG7Feed.WATCH_ONLY_REMIND_MS].
     */
    fun showWatchOnly(sinceMs: Long?) {}

    /**
     * Show, update or take down the silent notice of a stale Android bond, see `G7BondRepair`.
     * The status screen shows the same state with its Repair button, so a host without
     * notifications (a test host) loses nothing the user needs.
     */
    fun showBondRepair(state: G7BondRepairState) {}

    /**
     * How direct-to-watch messages reach a watch, or null when this host has no watch link.
     *
     * Null by default, so a host without a watch link (a test host) does not offer the feature at
     * all, rather than offering it and doing nothing. Android answers with the Wear OS data layer.
     */
    fun watchTransport(rxBus: RxBus): DexcomG7WatchTransport? = null

    /**
     * A scanner for the setup screens to drive themselves, separate from the driver's own.
     *
     * The start screen lists what is in range so the user can pick their sensor, which is a
     * different job from the driver's pre-connect wait for one known MAC.
     */
    fun screenScanner(): G7BleScanner

    /**
     * Tells which other apps are installed, for the start screen's warning about apps that fight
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

    /**
     * The screens of this plugin that the status screen opens through the host. [START] starts the
     * sensor that feeds the loop, [START_PRESOAK] a pre-soak sensor; each locks the Start screen on
     * its own slot, so the wrong kind of sensor cannot be started by accident.
     */
    enum class Screen { START, START_PRESOAK }

    /** Opens [screen]. */
    fun openScreen(screen: Screen)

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
