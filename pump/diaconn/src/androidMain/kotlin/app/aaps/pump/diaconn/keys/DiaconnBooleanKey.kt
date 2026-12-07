package app.aaps.pump.diaconn.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.diaconn.DiaconnStrings

enum class DiaconnBooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
) : BooleanPreferenceKey {

    LogInsulinChange("diaconn_g8_loginsulinchange", true, title = DiaconnStrings.diaconn_g8_loginsulinchange_title, summary = DiaconnStrings.diaconn_g8_loginsulinchange_summary),
    LogCannulaChange("diaconn_g8_logneedlechange", true, title = DiaconnStrings.diaconn_g8_logcanulachange_title, summary = DiaconnStrings.diaconn_g8_logcanulachange_summary),
    LogTubeChange("diaconn_g8_logtubechange", true, title = DiaconnStrings.diaconn_g8_logtubechange_title, summary = DiaconnStrings.diaconn_g8_logtubechange_summary),
    LogBatteryChange("diaconn_g8_logbatterychanges", true, title = DiaconnStrings.diaconn_g8_logbatterychange_title, summary = DiaconnStrings.diaconn_g8_logbatterychange_summary),
    SendLogsToCloud("diaconn_g8_cloudsend", true, title = DiaconnStrings.diaconn_g8_cloudsend_title, summary = DiaconnStrings.diaconn_g8_cloudsend_summary),
    ;
}
