package app.aaps.pump.medtrum.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.MedtrumStrings
import dev.zacsweers.metro.Inject

/** The Medtrum kinds in the alert settings, shown while a Medtrum patch is the pump. */
@Inject
class MedtrumAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = MedtrumStrings.medtrum
    override val kinds: List<AlertKind> = MedtrumAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is MedtrumPlugin
}
