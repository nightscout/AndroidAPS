package app.aaps.pump.omnipod.common.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings

enum class OmnipodBooleanPreferenceKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
) : BooleanPreferenceKey {

    BolusBeepsEnabled("AAPS.Omnipod.bolus_beeps_enabled", true, title = OmnipodCommonStrings.omnipod_common_preferences_bolus_beeps_enabled),
    SmbBeepsEnabled("AAPS.Omnipod.smb_beeps_enabled", true, title = OmnipodCommonStrings.omnipod_common_preferences_smb_beeps_enabled),
    BasalBeepsEnabled("AAPS.Omnipod.basal_beeps_enabled", false, title = OmnipodCommonStrings.omnipod_common_preferences_basal_beeps_enabled),
    TbrBeepsEnabled("AAPS.Omnipod.tbr_beeps_enabled", false, title = OmnipodCommonStrings.omnipod_common_preferences_tbr_beeps_enabled),
    ExpirationReminder(
        "AAPS.Omnipod.expiration_reminder_enabled", true,
        title = OmnipodCommonStrings.omnipod_common_preferences_expiration_reminder_enabled,
        summary = OmnipodCommonStrings.omnipod_common_preferences_expiration_reminder_enabled_summary
    ),
    ExpirationAlarm(
        "AAPS.Omnipod.expiration_alarm_enabled", true,
        title = OmnipodCommonStrings.omnipod_common_preferences_expiration_alarm_enabled,
        summary = OmnipodCommonStrings.omnipod_common_preferences_expiration_alarm_enabled_summary
    ),
    LowReservoirAlert("AAPS.Omnipod.low_reservoir_alert_enabled", true, title = OmnipodCommonStrings.omnipod_common_preferences_low_reservoir_alert_enabled);

    override val preferenceType: PreferenceType = PreferenceType.SWITCH
}
