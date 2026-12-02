package app.aaps.pump.dana.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaStrings

enum class DanaBooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val defaultedBySM: Boolean = false,
) : BooleanPreferenceKey {

    UseExtended("danar_useextended", true, title = DanaStrings.danar_useextended_title, defaultedBySM = true),
    LogCannulaChange("rs_logcanulachange", true, title = DanaStrings.rs_logcanulachange_title, summary = DanaStrings.rs_logcanulachange_summary),
    LogInsulinChange("rs_loginsulinchange", true, title = DanaStrings.rs_loginsulinchange_title, summary = DanaStrings.rs_loginsulinchange_summary),
    ;
}
