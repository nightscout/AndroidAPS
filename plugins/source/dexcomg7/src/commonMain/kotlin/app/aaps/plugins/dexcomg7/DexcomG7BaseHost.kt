package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.driver.g7ElapsedMs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.emulator.EmulatedG7Platform
import app.aaps.plugins.dexcomg7.emulator.G7EmulatorClock
import app.aaps.plugins.dexcomg7.emulator.G7SensorKind

/** What the hosts of the platforms have in common: the driver registry, the stores and the emulated sensors. */
abstract class DexcomG7BaseHost(private val config: Config) : DexcomG7Host {

    /** This phone, with its own Bluetooth. Asked on first use only, see [platform]. */
    protected abstract fun phonePlatform(): G7Platform

    /** The emulated sensors of the `emulate_dexcom_g7` option file, or null: the phone's Bluetooth is used. */
    protected val emulated: EmulatedG7Platform? by lazy {
        if (config.isEnabled(ExternalOptions.EMULATE_DEXCOM_G7)) EmulatedG7Platform(phonePlatform(), G7EmulatorClock(elapsedMs = ::g7ElapsedMs))
        else null
    }

    /** On first use, not in the constructor: nothing needs it until the plugin runs. */
    private val platform: G7Platform by lazy { emulated ?: phonePlatform() }

    override fun attachPlatform(driver: G7CgmDriver) = driver.attach(platform)

    /**
     * True unless the phone's Bluetooth is known to be switched off. A phone without Bluetooth, or one
     * that does not let the app ask, counts as on: then the driver's own message is shown as it is.
     */
    override fun bluetoothOn(): Boolean = platform.central.adapterState.value != AdapterState.OFF

    override val emulatorControl: CgmEmulatorControl? get() = emulated?.control

    override fun emulatedSensors(): List<DexcomG7Host.EmulatedSensor> {
        val sensors = emulated?.sensors?.all ?: return emptyList()
        // The start wizard offers the new and the running sensor. The expired one is for the emulator's own tests.
        return listOf(G7SensorKind.NEW, G7SensorKind.RUNNING).mapNotNull { kind -> sensors.firstOrNull { it.kind == kind && !it.paired } }
            .map { DexcomG7Host.EmulatedSensor(name = it.name, isNew = it.kind == G7SensorKind.NEW, applicatorCode = it.applicatorCode) }
    }

    override fun slotStore(namespace: String?): G7SensorStore =
        G7SensorStore(platform.sensorPrefs(G7SensorStore.prefsFileName(namespace)))

    override fun pairingCertsStore(): G7PairingCertsStore =
        G7PairingCertsStore(platform.sensorPrefs(G7PairingCertsStore.PREFS_FILE))

    override fun refusalStore(): G7AuthRefusalStore =
        G7AuthRefusalStore(platform.sensorPrefs(G7AuthRefusalStore.PREFS_FILE))

    override val stagingNamespace: String = G7CgmDrivers.STAGING_NAMESPACE

    override fun productionDriver(): G7CgmDriver = G7CgmDrivers.default()

    override fun stagingDriver(): G7CgmDriver = G7CgmDrivers.staging()

    override fun existingProductionDriver(): G7CgmDriver? = G7CgmDrivers.existingProduction()

    override fun existingStagingDriver(): G7CgmDriver? = G7CgmDrivers.existingStaging()

    override fun attachProductionDriver(watcher: G7GlucoseWatcher): G7CgmDriver =
        G7CgmDrivers.production(watcher)

    override fun promoteStagingInstance(): G7CgmDriver? = G7CgmDrivers.promoteStagingInstance()

    /** The start wizard's own scanner instance, with no hint until the wizard sets one. */
    override fun screenScanner(): G7BleScanner = platform.scanner(hint = null, slot = G7LogMarkers.SLOT_PRODUCTION)
}
