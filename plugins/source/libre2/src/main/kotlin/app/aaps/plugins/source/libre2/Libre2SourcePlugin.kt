package app.aaps.plugins.source.libre2

import android.Manifest
import android.annotation.SuppressLint
import app.aaps.plugins.source.libre2.alerts.Libre2AlertRules
import app.aaps.plugins.source.libre2.compose.IcPluginLibre2
import app.aaps.plugins.source.libre2.compose.Libre2ComposeContent
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.ports.Libre2NfcEntry
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.source.BgSourceGroup
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.CgmSecondSensorProvider
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorProblem
import app.aaps.core.interfaces.source.CgmSensorProblemProvider
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.CgmWarmupProvider
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * BG source that reads a FreeStyle Libre 2 / Libre 2 Plus sensor directly: NFC to start the
 * sensor and enable streaming, then one value every minute over Bluetooth. A setting can store
 * only one value every 2 to 5 minutes instead.
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(560)
@SingleIn(AppScope::class)
@Inject
class Libre2SourcePlugin(
    rh: ResourceHelper,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    notificationManager: NotificationManager,
    blePreCheck: BlePreCheck,
    private val manager: Libre2Manager,
    private val nfcEntry: Libre2NfcEntry
) : PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { _ -> Libre2ComposeContent(rh.gs(R.string.libre2_name), blePreCheck) }
        .icon(IcPluginLibre2)
        .pluginName(TextRef.AndroidRes(R.string.libre2_name))
        .preferencesVisibleInSimpleMode(false)
        // Without the native decoding the driver could not read a value. It must be visibly off, not on and dead.
        .enforce(EnforcedState.Disabled, TextRef.AndroidRes(R.string.libre2_native_missing)) { !manager.driverAvailable }
        .description(TextRef.AndroidRes(R.string.libre2_description)),
    ownPreferences = Libre2IntKey.entries,
    aapsLogger = aapsLogger, rh = rh, preferences = preferences, notificationManager = notificationManager
), CgmDriver, CgmWarmupProvider, CgmSensorProblemProvider, CgmSecondSensorProvider {

    override val sourceGroup = BgSourceGroup.DIRECT

    /** AAPS reads the sensor itself, so urgent low exists (`_docs/ALARMS.md`, decision 20). */
    override val attention: StateFlow<CgmAttention?> get() = manager.attention

    /**
     * The core enables the BG source that the user chose at each start. When that is Libre 2 but the decoding does not
     * load, the plugin is forced off and the core uses the default source: the user is told with an alert.
     */
    override fun setPluginEnabled(type: PluginType, newState: Boolean): Job? {
        if (type == PluginType.BGSOURCE && newState && !manager.driverAvailable) manager.raiseDecodingMissing()
        return super.setPluginEnabled(type, newState)
    }

    override suspend fun onStart() {
        // The core starts a plugin that it enabled also when the plugin is forced off. Without the decoding the driver
        // must stay off: no Bluetooth link, no NFC scan.
        nfcEntry.setEnabled(manager.driverAvailable)
        if (!manager.driverAvailable) return
        manager.setActive(true)
    }

    override suspend fun onStop() {
        nfcEntry.setEnabled(false)
        manager.setActive(false)
    }

    override fun hasSensorError(): Boolean = manager.sensors.value.let { sensors ->
        val statuses = manager.statuses.value
        sensors.isNotEmpty() && sensors.all { it.sensorState == Libre2AlertRules.SENSOR_FAILURE || it.errorSince > 0 || statuses[it.serial]?.readingError == true }
    }

    /** The sensor age limits follow it (acceptance B7: the source reports it, core decides). 0 while no sensor is known. */
    override val sensorLifetimeHours: StateFlow<Int> get() = manager.sensorLifetimeHours

    // The status lights of the overview. Lazy, so building the plugin does not read the sensor store.
    override val warmupStatus: StateFlow<CgmWarmupStatus?> by lazy { manager.overviewPart { it.warmup } }
    override val sensorProblem: StateFlow<CgmSensorProblem?> by lazy { manager.overviewPart { it.problem } }

    // The next sensor. The driver takes it into use by itself when the one before stops (see Libre2StoringSensor), so
    // there is no time to wait for and no switch.
    override val stagingState: StateFlow<StagingState> by lazy { manager.overviewPart { it.secondState } }
    override val stagingLifecycle: StateFlow<CgmSensorLifecycle?> by lazy { manager.overviewPart { it.second } }
    override val stagingEvidence: StateFlow<CgmStagingEvidence?> = MutableStateFlow(null)
    override val stagingSettleRemainingMs: StateFlow<Long?> = MutableStateFlow(null)

    @SuppressLint("InlinedApi")
    override fun requiredPermissions(): List<PermissionGroup> = listOf(
        PermissionGroup(
            permissions = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
            rationaleTitle = InterfacesStrings.permission_bluetooth_title,
            rationaleDescription = InterfacesStrings.permission_bluetooth_description,
        )
    )

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "bg_source_settings",
        title = pluginDescription.pluginName!!,
        items = listOf(
            Libre2IntKey.ReadingInterval
        ),
        icon = pluginDescription.icon
    )
}
