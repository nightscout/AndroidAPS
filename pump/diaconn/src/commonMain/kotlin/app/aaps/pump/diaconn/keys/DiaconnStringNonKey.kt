package app.aaps.pump.diaconn.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class DiaconnStringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    AppUuid("diaconn_g8_appuid", ""),
    PumpVersion("pump_version", ""),
    Address("diagonn_g8_address", ""),
    Name("Diaconn G8", ""),

    /**
     * When the pump states that are alerts started (a large time difference, the daily limit near), see
     * `DiaconnAlerts`: the same occurrence is raised again after an app restart, so a silence the user gave holds. Not
     * exported: it belongs to this phone and this pump.
     */
    AlertsRaisedAt("diaconn_alerts_raised_at", "", exportable = false),
}
