package app.aaps.pump.omnipod.dash.alerts

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.OmnipodDash
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.dash.OmnipodDashStrings
import dev.zacsweers.metro.Inject

/**
 * The Omnipod kinds in the alert settings, shown while Dash is the pump. Omnipod 5 has its own catalogue with the same
 * kinds (the same ids), so the settings show the kinds once, under the driver in use. Dash has no certificates.
 */
@Inject
class OmnipodDashAlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = OmnipodDashStrings.omnipod_dash_name
    override val kinds: List<AlertKind> = OmnipodAlertKind.entries - OmnipodAlertKind.CERTIFICATE_MISSING
    override fun inUse(): Boolean = activePlugin.activePumpInternal is OmnipodDash
}
