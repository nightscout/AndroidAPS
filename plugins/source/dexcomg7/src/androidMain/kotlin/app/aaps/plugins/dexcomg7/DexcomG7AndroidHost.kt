package app.aaps.plugins.dexcomg7

import android.content.Context
import android.content.Intent
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.LoggerUtils
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.plugins.dexcomg7.driver.G7AndroidPlatform
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7InstalledAppsAndroid
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.logs.DriverLogReader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [DexcomG7Host] on Android: the driver lines of `AndroidAPS.log` and the `connectedDevice`
 * foreground service.
 */
@ContributesBinding(AppScope::class, binding = binding<DexcomG7Host>())
@SingleIn(AppScope::class)
@Inject
class DexcomG7AndroidHost(
    private val context: Context,
    config: Config,
    // Functions, not the types: the plugin tests build this host around a bare Context, and they
    // never scan and never open the log screen.
    private val bleCentral: () -> BleCentral,
    private val loggerUtils: () -> LoggerUtils,
) : DexcomG7BaseHost(config) {

    /**
     * Resolved on first use, not in the constructor.
     *
     * Nothing here needs it until the plugin actually runs, and building the host must not depend
     * on a `Context` that can answer `getApplicationContext`. The visibility tests build the host
     * around a bare mock to read `showInList`, and they never reach a screen or a store.
     */
    private val appContext: Context by lazy { context.applicationContext }

    override fun phonePlatform(): G7Platform = G7AndroidPlatform(appContext, bleCentral)

    /** Emulated sensors use no radio, so they need no permission. */
    override fun bluetoothAllowed(): Boolean = emulated != null || G7BlePermissions.granted(appContext)

    override fun setSessionServiceWanted(wanted: Boolean) {
        if (wanted) DexcomG7SessionService.start(appContext)
        else DexcomG7SessionService.stop(appContext)
    }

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

    /** The ONE+ lines of `AndroidAPS.log`, for the log screen of the plugin. */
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
