package app.aaps.pump.tandem.common.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.mobi.TandemMobiPumpPlugin
import dev.zacsweers.metro.Inject

/** The Tandem kinds in the alert settings, shown while the Tandem is the pump. */
@Inject
class TandemAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(R.string.tandem_name_mobi_short)
    override val kinds: List<AlertKind> = TandemAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is TandemMobiPumpPlugin
}
