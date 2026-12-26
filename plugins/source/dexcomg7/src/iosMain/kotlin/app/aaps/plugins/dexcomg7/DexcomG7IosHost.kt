package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.showShareSheet
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7IosPlatform
import app.aaps.plugins.dexcomg7.driver.G7LogIos
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStateKey
import app.aaps.plugins.dexcomg7.logs.IosDriverLog
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationAllowedAlways
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** [DexcomG7Host] on iOS: the driver lines of the app's log file, and no watch. */
@ContributesBinding(AppScope::class, binding = binding<DexcomG7Host>())
@SingleIn(AppScope::class)
@Inject
class DexcomG7IosHost(
    config: Config,
    aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    // A function: the first use of the central makes iOS ask for Bluetooth
    private val bleCentral: () -> BleCentral,
) : DexcomG7BaseHost(config) {

    init {
        G7LogIos.logger = aapsLogger
        preferences.registerPreferences(G7SensorStateKey.entries)
    }

    override fun phonePlatform(): G7Platform = G7IosPlatform(preferences, bleCentral)

    /** Emulated sensors use no radio, so they need no permission. Reading the answer does not ask the user. */
    override fun bluetoothAllowed(): Boolean = emulated != null || CBManager.authorization == CBManagerAuthorizationAllowedAlways

    /**
     * Nothing to do. iOS has no such service: the app's `bluetooth-central` background mode lets iOS wake it when the
     * sensor answers the connect that the driver has placed, see [app.aaps.plugins.dexcomg7.driver.oem.StandingConnect].
     */
    override fun setSessionServiceWanted(wanted: Boolean) = Unit

    /** iOS does not tell which other apps are installed. */
    override val installedApps: G7InstalledApps? = null

    override suspend fun driverLog(): DexcomG7Host.DriverLog =
        DexcomG7Host.DriverLog(lines = withContext(Dispatchers.IO) { IosDriverLog.read() }, note = DexcomG7Strings.dexcom_g7_log_note_file)

    override fun shareLog(text: String) = dispatch_async(dispatch_get_main_queue()) { showShareSheet(listOf(text)) }
}
