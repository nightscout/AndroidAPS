package app.aaps.pump.dana.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.Dana
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.R
import dev.zacsweers.metro.Inject

/** The Dana kinds in the alert settings, shown while a Dana is the pump. One list for every Dana driver. */
@Inject
class DanaAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    /** The name of the Dana driver in use ("Dana-i/RS", "DanaR", ...), as the kinds are the same for all of them. */
    override val title: TextRef
        get() = (activePlugin.activePumpInternal as? PluginBase)?.name?.let { TextRef.Literal(it) }
            ?: TextRef.AndroidRes(R.string.danarspump)

    override val kinds: List<AlertKind> = DanaAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is Dana
}
