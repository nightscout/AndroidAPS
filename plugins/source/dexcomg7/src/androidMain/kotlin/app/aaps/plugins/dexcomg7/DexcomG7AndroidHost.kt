package app.aaps.plugins.dexcomg7

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.LoggerUtils
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.interfaces.ui.AndroidActivities
import app.aaps.plugins.dexcomg7.activities.DexcomG7StartActivity
import app.aaps.plugins.dexcomg7.driver.G7AndroidPlatform
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7InstalledAppsAndroid
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScannerAndroid
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.emulator.EmulatedG7Platform
import app.aaps.plugins.dexcomg7.emulator.G7EmulatorClock
import app.aaps.plugins.dexcomg7.logs.DriverLogReader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [DexcomG7Host] on Android: the driver registry, the start screen, the driver
 * lines of `AndroidAPS.log`, the `connectedDevice` foreground service and the status-bar warm-up
 * notification.
 */
@ContributesBinding(AppScope::class, binding = binding<DexcomG7Host>())
@SingleIn(AppScope::class)
@Inject
class DexcomG7AndroidHost(
    private val context: Context,
    private val config: Config,
    private val androidActivities: AndroidActivities,
    // A function, not the type: the plugin tests build this host around a bare Context, and they
    // never open the log screen.
    private val loggerUtils: () -> LoggerUtils,
) : DexcomG7Host {

    /**
     * Resolved on first use, not in the constructor.
     *
     * Nothing here needs it until the plugin actually runs, and building the host must not depend
     * on a `Context` that can answer `getApplicationContext`. The visibility tests build the host
     * around a bare mock to read `showInList`, and they never reach a screen or a store.
     */
    private val appContext: Context by lazy { context.applicationContext }

    /** The emulated sensors of the `emulate_dexcom_g7` option file, or null: the phone's Bluetooth is used. */
    private val emulated: EmulatedG7Platform? by lazy {
        if (config.isEnabled(ExternalOptions.EMULATE_DEXCOM_G7)) {
            EmulatedG7Platform(G7AndroidPlatform(appContext), G7EmulatorClock(elapsedMs = SystemClock::elapsedRealtime))
        } else null
    }

    private val platform: G7Platform by lazy { emulated ?: G7AndroidPlatform(appContext) }

    override fun attachPlatform(driver: G7CgmDriver) = driver.attach(platform)

    /**
     * True unless the phone's Bluetooth is known to be switched off. A phone without Bluetooth, or one
     * that does not let the app ask, counts as on: then the driver's own message is shown as it is.
     */
    override fun bluetoothOn(): Boolean =
        emulated != null || try {
            appContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != false
        } catch (_: SecurityException) {
            true
        }

    override fun slotStore(namespace: String?): G7SensorStore =
        G7SensorStore(platform.sensorPrefs(G7SensorStore.prefsFileName(namespace)))

    override fun pairingCertsStore(): G7PairingCertsStore =
        G7PairingCertsStore(platform.sensorPrefs(G7PairingCertsStore.PREFS_FILE))

    override fun refusalStore(): G7AuthRefusalStore =
        G7AuthRefusalStore(platform.sensorPrefs(G7AuthRefusalStore.PREFS_FILE))

    override val stagingNamespace: String = G7CgmDrivers.STAGING_NAMESPACE

    private val warmupNotification by lazy {
        DexcomG7WarmupNotification(
            context = appContext,
            openPlugin = { androidActivities.openPlugin(appContext, DexcomG7Plugin::class) },
            bluetoothOn = ::bluetoothOn,
        )
    }

    override fun productionDriver(): G7CgmDriver = G7CgmDrivers.default()

    override fun stagingDriver(): G7CgmDriver = G7CgmDrivers.staging()

    override fun existingProductionDriver(): G7CgmDriver? = G7CgmDrivers.existingProduction()

    override fun existingStagingDriver(): G7CgmDriver? = G7CgmDrivers.existingStaging()

    override fun attachProductionDriver(watcher: G7GlucoseWatcher): G7CgmDriver =
        G7CgmDrivers.production(watcher)

    override fun promoteStagingInstance(): G7CgmDriver? = G7CgmDrivers.promoteStagingInstance()

    override fun setSessionServiceWanted(wanted: Boolean) {
        if (wanted) DexcomG7SessionService.start(appContext)
        else DexcomG7SessionService.stop(appContext)
    }

    override fun showWarmup(state: G7WarmupState) = warmupNotification.update(state)

    override fun cancelWarmupNotification() = warmupNotification.cancel()

    override fun alert(message: String) = warmupNotification.alert(message)

    override fun showWatchOnly(sinceMs: Long?) = warmupNotification.watchOnly(sinceMs)

    override fun showBondRepair(state: G7BondRepairState) = warmupNotification.bondRepair(state)

    /** The start screen's own scanner instance, with no hint until the screen sets one. */
    override fun screenScanner(): G7BleScanner =
        emulated?.scanner() ?: G7BleScannerAndroid(appContext, sessionHint = null)

    /**
     * The Wear OS data layer. `EventMobileToWear` is picked up by the wear plugin, which sends it to
     * the connected watch; with no watch or the wear plugin off, the message simply goes nowhere,
     * and the Status screen says the watch has not answered.
     *
     * Emulated sensors have no watch link: the watch has a real radio, so it cannot hear them, and their keys would
     * take the place of the real ones there.
     */
    override fun watchTransport(rxBus: RxBus): DexcomG7WatchTransport? =
        if (emulated != null) null
        else DexcomG7WatchTransport { message -> rxBus.send(EventMobileToWear(message)) }

    /** Android can list the installed apps it declares in its manifest `<queries>`. */
    override val installedApps: G7InstalledApps by lazy { G7InstalledAppsAndroid(appContext) }

    override fun openScreen(screen: DexcomG7Host.Screen) = when (screen) {
        DexcomG7Host.Screen.START         -> appContext.startActivity(
            DexcomG7StartActivity.intent(appContext, SensorSlot.PRODUCTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        DexcomG7Host.Screen.START_PRESOAK -> appContext.startActivity(
            DexcomG7StartActivity.intent(appContext, SensorSlot.STAGING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** The ONE+ lines of `AndroidAPS.log`, as the driver log Activity reads them. */
    override suspend fun driverLog(): DexcomG7Host.DriverLog {
        val lines = withContext(Dispatchers.IO) {
            DriverLogReader.read(loggerUtils().logDirectory, setOf(G7LogMarkers.TAG))
        }
        return DexcomG7Host.DriverLog(lines = lines, note = DexcomG7Strings.dexcom_g7_log_note_file)
    }

    override fun shareLog(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        appContext.startActivity(
            Intent.createChooser(send, appContext.getString(R.string.cgm_driver_log_share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
