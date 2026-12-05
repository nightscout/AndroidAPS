package app.aaps.plugins.source

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.icons.IcPluginNsClientBg
import app.aaps.plugins.source.compose.BgSourceComposeContent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding

@ContributesBinding(AppScope::class, binding = binding<NSClientSource>())
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(410)
@SingleIn(AppScope::class)
@Inject
class NSClientSourcePlugin(
    override val rh: TextResolver,
    aapsLogger: AAPSLogger,
    private val config: Config,
    notificationManager: NotificationManager,
    private val preferences: Preferences
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.BGSOURCE)
        .composeContent { plugin ->
            BgSourceComposeContent(
                title = rh.gs(SourceStrings.ns_client_bg)
            )
        }
        .icon(IcPluginNsClientBg)
        .pluginName(SourceStrings.ns_client_bg)
        .description(SourceStrings.description_source_ns_client)
        // Forced on for a client, which has no other BG source. On a master it stays the user's choice, so
        // this is one-sided on purpose - no forced-off half.
        .enforce(EnforcedState.Enabled) { config.AAPSCLIENT }
        .setDefault(config.AAPSCLIENT),
    aapsLogger, rh, notificationManager
), BgSource, NSClientSource {

    /**
     * A client has no sensor of its own: its fingerstick goes to the master. So the answer of a client is the
     * answer of the master, which the master sends in its configuration doc. With it the client shows the same
     * Calibration button and dialog as the master, and does not fit its own line on readings the sensor of the
     * master has corrected already.
     *
     * Always false on a master that reads its BG from Nightscout: no sensor is behind this source there.
     */
    override fun calibratesInSensor(): Boolean =
        config.AAPSCLIENT && preferences.get(BooleanNonKey.SensorCalibrationOnMainPhone)
}
