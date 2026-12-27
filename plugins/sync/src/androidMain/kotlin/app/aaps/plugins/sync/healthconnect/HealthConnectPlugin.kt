package app.aaps.plugins.sync.healthconnect

import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorHeart
import app.aaps.core.data.model.GV
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.healthconnect.compose.HealthConnectComposeContent
import app.aaps.plugins.sync.healthconnect.keys.HealthConnectLongKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onStart

/** Writes the glucose values of every BG source to Health Connect. It reads nothing from there. See [HealthConnectSync]. */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(380)
@SingleIn(AppScope::class)
@Inject
class HealthConnectPlugin(
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    preferences: Preferences,
    notificationManager: NotificationManager,
    dateUtil: DateUtil,
    private val persistenceLayer: PersistenceLayer,
    private val sync: HealthConnectSync
) : PluginBaseWithPreferences(
    pluginDescription = PluginDescription()
        .mainType(PluginType.SYNC)
        .composeContent { HealthConnectComposeContent(sync, dateUtil) }
        .icon(Icons.Filled.MonitorHeart)
        .pluginName(SyncStrings.health_connect)
        .description(SyncStrings.health_connect_description),
    ownPreferences = HealthConnectLongKey.entries,
    aapsLogger, rh, preferences, notificationManager
) {

    private var scope: CoroutineScope? = null

    override suspend fun onStart() {
        super.onStart()
        sync.start()
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        persistenceLayer.observeChanges<GV>()
            // Once at the start too, for what was not written before the app ended
            .onStart { emit(emptyList()) }
            .conflate()
            .collectResilient(newScope, aapsLogger, LTag.CORE) { sync.sync() }
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        sync.stop()
        super.onStop()
    }

    // From Android 14 on it is a normal permission of the system, so the permission sheet of the app can ask for it.
    // Before that Health Connect is an app of its own, and only the screen of this plugin can ask.
    override fun requiredPermissions(): List<PermissionGroup> =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) emptyList()
        else listOf(
            PermissionGroup(
                permissions = listOf(HealthConnectStore.WRITE_PERMISSION),
                rationaleTitle = SyncStrings.health_connect,
                rationaleDescription = SyncStrings.health_connect_info_what,
                optional = true
            )
        )
}
