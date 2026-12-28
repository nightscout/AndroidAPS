package app.aaps.pump.omnipod.eros.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.common.hw.rileylink.keys.RileylinkBooleanPreferenceKey
import app.aaps.pump.omnipod.eros.R

enum class ErosBooleanPreferenceKey(
    override val key: String,
    override val defaultValue: Boolean,
    private val titleResId: Int,
    override val dependency: BooleanPreferenceKey? = null,
) : BooleanPreferenceKey {

    BatteryChangeLogging("AAPS.Omnipod.enable_battery_change_logging", false, titleResId = R.string.omnipod_eros_preferences_battery_change_logging_enabled, dependency = RileylinkBooleanPreferenceKey.ShowReportedBatteryLevel),
    ShowSuspendDeliveryButton("AAPS.Omnipod.suspend_delivery_button_enabled", false, titleResId = R.string.omnipod_eros_preferences_suspend_delivery_button_enabled),
    ShowPulseLogButton("AAPS.Omnipod.pulse_log_button_enabled", false, titleResId = R.string.omnipod_eros_preferences_pulse_log_button_enabled),
    ShowRileyLinkStatsButton("AAPS.Omnipod.rileylink_stats_button_enabled", false, titleResId = R.string.omnipod_eros_preferences_riley_link_stats_button_enabled),
    TimeChangeEnabled("AAPS.Omnipod.time_change_enabled", true, titleResId = R.string.omnipod_eros_preferences_time_change_enabled),
    SoundUncertainTbrNotification("AAPS.Omnipod.notification_uncertain_tbr_sound_enabled", true, titleResId = R.string.omnipod_eros_preferences_notification_uncertain_tbr_sound_enabled),
    SoundUncertainSmbNotification("AAPS.Omnipod.notification_uncertain_smb_sound_enabled", true, titleResId = R.string.omnipod_eros_preferences_notification_uncertain_smb_sound_enabled),
    SoundUncertainBolusNotification("AAPS.Omnipod.notification_uncertain_bolus_sound_enabled", true, titleResId = R.string.omnipod_eros_preferences_notification_uncertain_bolus_sound_enabled),
    AutomaticallyAcknowledgeAlerts("AAPS.Omnipod.automatically_acknowledge_alerts_enabled", false, titleResId = R.string.omnipod_eros_preferences_automatically_silence_alerts),
    ;

    override val title: TextRef = TextRef.AndroidRes(titleResId)
}
