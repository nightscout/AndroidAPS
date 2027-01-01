package app.aaps.pump.medtrum.extension

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.comm.enums.AlarmState

/** The name of the alarm in the app. */
val AlarmState.label: TextRef
    get() = when (this) {
        AlarmState.NONE                 -> MedtrumStrings.alarm_none
        AlarmState.PUMP_LOW_BATTERY     -> MedtrumStrings.alarm_pump_low_battery
        AlarmState.PUMP_LOW_RESERVOIR   -> MedtrumStrings.alarm_pump_low_reservoir
        AlarmState.PUMP_EXPIRES_SOON    -> MedtrumStrings.alarm_pump_expires_soon
        AlarmState.LOW_BG_SUSPENDED     -> MedtrumStrings.alarm_low_bg_suspended
        AlarmState.LOW_BG_SUSPENDED2    -> MedtrumStrings.alarm_low_bg_suspended2
        AlarmState.AUTO_SUSPENDED       -> MedtrumStrings.alarm_auto_suspended
        AlarmState.HOURLY_MAX_SUSPENDED -> MedtrumStrings.alarm_hourly_max_suspended
        AlarmState.DAILY_MAX_SUSPENDED  -> MedtrumStrings.alarm_daily_max_suspended
        AlarmState.SUSPENDED            -> MedtrumStrings.alarm_suspended
        AlarmState.PAUSED               -> MedtrumStrings.alarm_paused
        AlarmState.OCCLUSION            -> MedtrumStrings.alarm_occlusion
        AlarmState.EXPIRED              -> MedtrumStrings.alarm_expired
        AlarmState.RESERVOIR_EMPTY      -> MedtrumStrings.alarm_reservoir_empty
        AlarmState.PATCH_FAULT          -> MedtrumStrings.alarm_patch_fault
        AlarmState.PATCH_FAULT2         -> MedtrumStrings.alarm_patch_fault // To avoid confusion, medtrum app also doesn't show patch fault 2
        AlarmState.BASE_FAULT           -> MedtrumStrings.alarm_base_fault
        AlarmState.BATTERY_OUT          -> MedtrumStrings.alarm_battery_out
        AlarmState.NO_CALIBRATION       -> MedtrumStrings.alarm_no_calibration
    }
