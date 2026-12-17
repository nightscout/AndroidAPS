package app.aaps.pump.omnipod.omnipod5.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import dev.zacsweers.metro.Inject
import app.aaps.pump.omnipod.omnipod5.R as O5R

/**
 * The Omnipod kinds in the alert settings, shown while Omnipod 5 is the pump. Dash has its own catalogue with the same
 * kinds (the same ids) but the one of the certificate, so the settings show the kinds once, under the driver in use.
 */
@Inject
class O5AlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(O5R.string.omnipod_5_name)
    override val kinds: List<AlertKind> = OmnipodAlertKind.entries
    override fun inUse(): Boolean = activePlugin.activePumpInternal is O5PumpPlugin
}
