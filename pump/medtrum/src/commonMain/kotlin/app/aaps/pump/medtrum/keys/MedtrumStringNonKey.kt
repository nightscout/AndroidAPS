package app.aaps.pump.medtrum.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class MedtrumStringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    SnInput("sn_input", "0"),
    ActualBasalProfile("actual_basal_profile", "0"),
    ActiveAlarms("active_alarms", ""),
    AlertsRaisedAt("medtrum_alerts_raised_at", "", exportable = false),
    SwVersion("sw_version", ""),

    /** iOS only, see `MedtrumConnection.storedBase`. Not exported: iOS gives each phone an id of its own for the same base. */
    KnownBase("medtrum_known_base", "", exportable = false),
}
