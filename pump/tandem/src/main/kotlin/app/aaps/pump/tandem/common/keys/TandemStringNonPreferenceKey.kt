package app.aaps.pump.tandem.common.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey

enum class TandemStringNonPreferenceKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean) : StringNonPreferenceKey {

    HistorySummaryData("tandem_history_summary", "", true),

    /** The last full TBR and bolus ids per pump serial, see `PumpIdRounds`. Exported, so a settings import keeps the rounds. */
    PumpIdRounds("tandem_pump_id_rounds", "", true),

    /** When each alert that lasts began, as `serial|key=time,key=time`. Kept by `TandemAlerts`. */
    AlertsRaisedAt("tandem_alerts_raised_at", "", exportable = false)

}