package app.aaps.cgm.libre2

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import app.aaps.cgm.libre2.compose.Libre2ComposeContent
import app.aaps.cgm.libre2.keys.Libre2IntKey
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withChangeGuard
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.activities.HealthConnectPermissionActivity
import app.aaps.core.ui.compose.icons.IcGenericCgm
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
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
    private val context: Context,
    private val healthConnect: Libre2HealthConnect
) : PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { _ -> Libre2ComposeContent(rh.gs(R.string.libre2_name), blePreCheck) }
        .icon(IcGenericCgm)
        .pluginName(TextRef.AndroidRes(R.string.libre2_name))
        .preferencesVisibleInSimpleMode(false)
        .description(TextRef.AndroidRes(R.string.libre2_description)),
    ownPreferences = Libre2IntKey.entries,
    aapsLogger = aapsLogger, rh = rh, preferences = preferences, notificationManager = notificationManager
), CgmDriver {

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
        sensors.isNotEmpty() && sensors.all { it.sensorState == SENSOR_FAILURE || it.errorSince > 0 || statuses[it.serial]?.readingError == true }
    }

    /**
     * The wear time of the newest sensor that streams, so the sensor age limits follow it (acceptance B7: the source
     * reports it, core decides). 0 while no sensor is known.
     */
    override val sensorLifetimeHours: Int
        get() = manager.sensors.value.filter { it.streamingEnabled && it.start > 0 }.maxByOrNull { it.start }?.wearMinutes?.div(60) ?: 0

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
            Libre2IntKey.ReadingInterval,
            BooleanKey.BgSourceExportToHealthConnect.withChangeGuard { enabled ->
                when {
                    !enabled -> null
                    !healthConnect.isAvailable() -> rh.gs(CoreUiStrings.health_connect_unavailable)
                    else -> try {
                        context.startActivity(
                            Intent(context, HealthConnectPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        null
                    } catch (e: ActivityNotFoundException) {
                        Libre2Log.e("${Libre2LogMarkers.ERROR}: opening Health Connect permission failed: ${e.message}", e)
                        rh.gs(CoreUiStrings.health_connect_permission_failed)
                    }
                }
            }
        ),
        icon = pluginDescription.icon
    )

    private companion object {

        const val SENSOR_FAILURE = 6
    }
}
