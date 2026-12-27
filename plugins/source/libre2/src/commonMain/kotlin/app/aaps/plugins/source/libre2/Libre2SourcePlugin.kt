package app.aaps.plugins.source.libre2

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.bluetoothPermissionGroup
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.BgSourceGroup
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.withChangeGuard
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.plugins.source.libre2.alerts.Libre2AlertRules
import app.aaps.plugins.source.libre2.compose.IcPluginLibre2
import app.aaps.plugins.source.libre2.compose.Libre2ComposeContent
import app.aaps.plugins.source.libre2.di.Libre2EmulatorHost
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
import app.aaps.plugins.source.libre2.ports.Libre2Phone
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.StateFlow

/**
 * BG source that reads a FreeStyle Libre 2 / Libre 2 Plus sensor directly: NFC to start the
 * sensor and enable streaming, then one value every minute over Bluetooth. A setting can store
 * only one value every 2 to 5 minutes instead.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2SourcePlugin(
    rh: TextResolver,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    notificationManager: NotificationManager,
    bleReadyCheck: BleReadyCheck,
    bleCentral: BleCentral,
    emulatorHost: Libre2EmulatorHost,
    phone: Libre2Phone,
    private val manager: Libre2Manager,
    private val healthExport: Libre2HealthExport
) : PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { _ -> Libre2ComposeContent(rh.gs(Libre2Strings.libre2_name), bleReadyCheck, emulatorHost.emulator?.central ?: bleCentral, phone) }
        .icon(IcPluginLibre2)
        .pluginName(Libre2Strings.libre2_name)
        .preferencesVisibleInSimpleMode(false)
        .description(Libre2Strings.libre2_description),
    ownPreferences = Libre2IntKey.entries,
    aapsLogger = aapsLogger, rh = rh, preferences = preferences, notificationManager = notificationManager
), CgmDriver {

    override val sourceGroup = BgSourceGroup.DIRECT

    /** AAPS reads the sensor itself, so urgent low exists (`_docs/ALARMS.md`, decision 20). */
    override val attention: StateFlow<CgmAttention?> get() = manager.attention

    override suspend fun onStart() {
        manager.setActive(true)
    }

    override suspend fun onStop() {
        manager.setActive(false)
    }

    override fun hasSensorError(): Boolean = manager.sensors.value.let { sensors ->
        val statuses = manager.statuses.value
        sensors.isNotEmpty() && sensors.all { it.sensorState == Libre2AlertRules.SENSOR_FAILURE || it.errorSince > 0 || statuses[it.serial]?.readingError == true }
    }

    /** The sensor age limits follow it (acceptance B7: the source reports it, core decides). 0 while no sensor is known. */
    override val sensorLifetimeHours: StateFlow<Int> get() = manager.sensorLifetimeHours

    /** The status lights of the overview. Lazy, so building the plugin does not read the sensor store. */
    override val sensorState: StateFlow<CgmSensorState> by lazy { manager.overviewPart { it.state } }

    override fun requiredPermissions(): List<PermissionGroup> = listOfNotNull(bluetoothPermissionGroup())

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "bg_source_settings",
        title = pluginDescription.pluginName!!,
        items = listOf(
            Libre2IntKey.ReadingInterval,
            BooleanKey.BgSourceExportToHealthConnect.withChangeGuard { enabled ->
                when {
                    !enabled                     -> null
                    !healthExport.isAvailable()  -> rh.gs(CoreUiStrings.health_connect_unavailable)
                    healthExport.askPermission() -> null
                    else                         -> rh.gs(CoreUiStrings.health_connect_permission_failed)
                }
            }
        ),
        icon = pluginDescription.icon
    )
}
