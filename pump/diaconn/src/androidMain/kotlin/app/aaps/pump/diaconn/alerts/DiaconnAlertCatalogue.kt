package app.aaps.pump.diaconn.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.Diaconn
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.diaconn.R
import dev.zacsweers.metro.Inject

/** The Diaconn G8 kinds in the alert settings, shown while the Diaconn G8 is the pump. */
@Inject
class DiaconnAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(R.string.diaconn_g8_pump)
    override val kinds: List<AlertKind> = DiaconnAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is Diaconn
}
