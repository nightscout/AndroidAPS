package info.nightscout.pump.combov2.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import info.nightscout.pump.combov2.ComboV2Plugin
import info.nightscout.pump.combov2.R

/** The Combo kinds in the alert settings, shown while the Combo is the pump. */
@ContributesIntoSet(AppScope::class, binding = binding<AlertKindCatalogue>())
@Inject
class ComboAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(R.string.combov2_plugin_name)
    override val kinds: List<AlertKind> = ComboAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is ComboV2Plugin
}
