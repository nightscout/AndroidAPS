package app.aaps.pump.equil.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.R
import dev.zacsweers.metro.Inject

/** The Equil kinds in the alert settings, shown while the Equil is the pump. */
@Inject
class EquilAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(R.string.equil_name)
    override val kinds: List<AlertKind> = EquilAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is EquilPumpPlugin
}
