package app.aaps.pump.medtrum.extension

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState

/** The name of the state for the user. */
val MedtrumPumpState.label: TextRef
    get() = when (this) {
        MedtrumPumpState.NONE                 -> MedtrumStrings.alarm_none
        MedtrumPumpState.IDLE                 -> MedtrumStrings.status_idle
        MedtrumPumpState.FILLED               -> MedtrumStrings.status_filled
        MedtrumPumpState.PRIMING              -> MedtrumStrings.status_priming
        MedtrumPumpState.PRIMED               -> MedtrumStrings.status_primed
        MedtrumPumpState.EJECTING             -> MedtrumStrings.status_ejecting
        MedtrumPumpState.EJECTED              -> MedtrumStrings.status_ejected
        MedtrumPumpState.ACTIVE,
        MedtrumPumpState.ACTIVE_ALT           -> MedtrumStrings.status_active
        MedtrumPumpState.LOW_BG_SUSPENDED     -> MedtrumStrings.alarm_low_bg_suspended
        MedtrumPumpState.LOW_BG_SUSPENDED2    -> MedtrumStrings.alarm_low_bg_suspended2
        MedtrumPumpState.AUTO_SUSPENDED       -> MedtrumStrings.alarm_auto_suspended
        MedtrumPumpState.HOURLY_MAX_SUSPENDED -> MedtrumStrings.alarm_hourly_max_suspended
        MedtrumPumpState.DAILY_MAX_SUSPENDED  -> MedtrumStrings.alarm_daily_max_suspended
        MedtrumPumpState.SUSPENDED            -> MedtrumStrings.alarm_suspended
        MedtrumPumpState.PAUSED               -> MedtrumStrings.alarm_paused
        MedtrumPumpState.OCCLUSION            -> MedtrumStrings.alarm_occlusion
        MedtrumPumpState.EXPIRED              -> MedtrumStrings.alarm_expired
        MedtrumPumpState.RESERVOIR_EMPTY      -> MedtrumStrings.alarm_reservoir_empty
        MedtrumPumpState.PATCH_FAULT,
        MedtrumPumpState.PATCH_FAULT2         -> MedtrumStrings.alarm_patch_fault // As the Medtrum app, which does not show fault 2
        MedtrumPumpState.BASE_FAULT           -> MedtrumStrings.alarm_base_fault
        MedtrumPumpState.BATTERY_OUT          -> MedtrumStrings.alarm_battery_out
        MedtrumPumpState.NO_CALIBRATION       -> MedtrumStrings.alarm_no_calibration
        MedtrumPumpState.STOPPED              -> MedtrumStrings.status_stopped
    }
