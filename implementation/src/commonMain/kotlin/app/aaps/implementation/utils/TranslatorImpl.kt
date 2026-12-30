package app.aaps.implementation.utils

import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.LogSource
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.siteRotation.textRef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class TranslatorImpl internal constructor(
    private val rh: TextResolver
) : Translator {

    override fun translate(action: Action): String = when (action) {
        Action.BOLUS                           -> rh.gs(CoreUiStrings.uel_bolus)
        Action.BOLUS_CALCULATOR_RESULT         -> rh.gs(CoreUiStrings.uel_bolus_calculator)
        Action.BOLUS_CALCULATOR_RESULT_REMOVED -> rh.gs(CoreUiStrings.uel_bolus_calculator)
        Action.SMB                             -> rh.gs(CoreUiStrings.smb_shortname)
        Action.BOLUS_ADVISOR                   -> rh.gs(CoreUiStrings.uel_bolus_advisor)
        Action.EXTENDED_BOLUS                  -> rh.gs(CoreUiStrings.uel_extended_bolus)
        Action.SUPERBOLUS_TBR                  -> rh.gs(CoreUiStrings.uel_superbolus_tbr)
        Action.CARBS                           -> rh.gs(CoreUiStrings.uel_carbs)
        Action.EXTENDED_CARBS                  -> rh.gs(InterfacesStrings.uel_extended_carbs)
        Action.TEMP_BASAL                      -> rh.gs(CoreUiStrings.uel_temp_basal)
        Action.TT                              -> rh.gs(CoreUiStrings.uel_tt)
        Action.NEW_PROFILE                     -> rh.gs(CoreUiStrings.uel_new_profile)
        Action.CLONE_PROFILE                   -> rh.gs(CoreUiStrings.uel_clone_profile)
        Action.STORE_PROFILE                   -> rh.gs(CoreUiStrings.uel_store_profile)
        Action.PROFILE_SWITCH                  -> rh.gs(CoreUiStrings.uel_profile_switch)
        Action.PROFILE_SWITCH_CLONED           -> rh.gs(CoreUiStrings.uel_profile_switch_cloned)
        Action.CLOSED_LOOP_MODE                -> rh.gs(CoreUiStrings.uel_closed_loop_mode)
        Action.LGS_LOOP_MODE                   -> rh.gs(CoreUiStrings.uel_lgs_loop_mode)
        Action.OPEN_LOOP_MODE                  -> rh.gs(CoreUiStrings.uel_open_loop_mode)
        Action.LOOP_DISABLED                   -> rh.gs(CoreUiStrings.uel_loop_disabled)
        Action.LOOP_RESUME                     -> rh.gs(CoreUiStrings.uel_loop_resumed)
        Action.PUMP_RUNNING                    -> rh.gs(CoreUiStrings.uel_pump_running)
        Action.RECONNECT                       -> rh.gs(CoreUiStrings.uel_reconnect)
        Action.DISCONNECT                      -> rh.gs(CoreUiStrings.uel_disconnect)
        Action.RESUME                          -> rh.gs(CoreUiStrings.uel_resume)
        Action.SUSPEND                         -> rh.gs(CoreUiStrings.uel_suspend)
        Action.HW_PUMP_ALLOWED                 -> rh.gs(CoreUiStrings.uel_hw_pump_allowed)
        Action.CLEAR_PAIRING_KEYS              -> rh.gs(CoreUiStrings.uel_clear_pairing_keys)
        Action.ACCEPTS_TEMP_BASAL              -> rh.gs(CoreUiStrings.uel_accepts_temp_basal)
        Action.CANCEL_TEMP_BASAL               -> rh.gs(CoreUiStrings.uel_cancel_temp_basal)
        Action.CANCEL_BOLUS                    -> rh.gs(CoreUiStrings.uel_cancel_bolus)
        Action.CANCEL_EXTENDED_BOLUS           -> rh.gs(CoreUiStrings.uel_cancel_extended_bolus)
        Action.CANCEL_TT                       -> rh.gs(CoreUiStrings.uel_cancel_tt)
        Action.CAREPORTAL                      -> rh.gs(CoreUiStrings.uel_careportal)
        Action.SENSOR_LOCATION                 -> rh.gs(CoreUiStrings.uel_sensor_location)
        Action.SITE_CHANGE                     -> rh.gs(CoreUiStrings.uel_site_change)
        Action.SITE_LOCATION                   -> rh.gs(CoreUiStrings.uel_site_location)
        Action.RESERVOIR_CHANGE                -> rh.gs(CoreUiStrings.uel_reservoir_change)
        Action.CALIBRATION                     -> rh.gs(CoreUiStrings.uel_calibration)
        Action.PRIME_BOLUS                     -> rh.gs(CoreUiStrings.uel_prime_bolus)
        Action.TREATMENT                       -> rh.gs(CoreUiStrings.uel_treatment)
        Action.CAREPORTAL_NS_REFRESH           -> rh.gs(CoreUiStrings.uel_careportal_ns_refresh)
        Action.PROFILE_SWITCH_NS_REFRESH       -> rh.gs(CoreUiStrings.uel_profile_switch_ns_refresh)
        Action.TREATMENTS_NS_REFRESH           -> rh.gs(CoreUiStrings.uel_treatments_ns_refresh)
        Action.TT_NS_REFRESH                   -> rh.gs(CoreUiStrings.uel_tt_ns_refresh)
        Action.AUTOMATION_REMOVED              -> rh.gs(CoreUiStrings.uel_automation_removed)
        Action.BG_REMOVED                      -> rh.gs(CoreUiStrings.uel_bg_removed)
        Action.CALIBRATION_REMOVED             -> rh.gs(CoreUiStrings.uel_calibration_removed)
        Action.CAREPORTAL_REMOVED              -> rh.gs(CoreUiStrings.uel_careportal_removed)
        Action.BOLUS_REMOVED                   -> rh.gs(CoreUiStrings.uel_bolus_removed)
        Action.CARBS_REMOVED                   -> rh.gs(CoreUiStrings.uel_carbs_removed)
        Action.TEMP_BASAL_REMOVED              -> rh.gs(CoreUiStrings.uel_temp_basal_removed)
        Action.EXTENDED_BOLUS_REMOVED          -> rh.gs(CoreUiStrings.uel_extended_bolus_removed)
        Action.FOOD                            -> rh.gs(CoreUiStrings.uel_food)
        Action.FOOD_REMOVED                    -> rh.gs(CoreUiStrings.uel_food_removed)
        Action.PROFILE_REMOVED                 -> rh.gs(CoreUiStrings.uel_profile_removed)
        Action.PROFILE_SWITCH_REMOVED          -> rh.gs(CoreUiStrings.uel_profile_switch_removed)
        Action.RESTART_EVENTS_REMOVED          -> rh.gs(CoreUiStrings.uel_restart_events_removed)
        Action.TREATMENT_REMOVED               -> rh.gs(CoreUiStrings.uel_treatment_removed)
        Action.TT_REMOVED                      -> rh.gs(CoreUiStrings.uel_tt_removed)
        Action.NS_PAUSED                       -> rh.gs(CoreUiStrings.uel_ns_paused)
        Action.NS_RESUME                       -> rh.gs(CoreUiStrings.uel_ns_resume)
        Action.NS_QUEUE_CLEARED                -> rh.gs(CoreUiStrings.uel_ns_queue_cleared)
        Action.NS_SETTINGS_COPIED              -> rh.gs(CoreUiStrings.uel_ns_settings_copied)
        Action.ERROR_DIALOG_OK                 -> rh.gs(CoreUiStrings.uel_error_dialog_ok)
        Action.ERROR_DIALOG_MUTE               -> rh.gs(CoreUiStrings.uel_error_dialog_mute)
        Action.ERROR_DIALOG_MUTE_5MIN          -> rh.gs(CoreUiStrings.uel_error_dialog_mute_5min)
        Action.OBJECTIVE_STARTED               -> rh.gs(CoreUiStrings.uel_objective_started)
        Action.OBJECTIVE_UNSTARTED             -> rh.gs(CoreUiStrings.uel_objective_unstarted)
        Action.OBJECTIVES_SKIPPED              -> rh.gs(CoreUiStrings.uel_objectives_skipped)
        Action.STAT_RESET                      -> rh.gs(CoreUiStrings.uel_stat_reset)
        Action.DELETE_LOGS                     -> rh.gs(CoreUiStrings.uel_delete_logs)
        Action.DELETE_FUTURE_TREATMENTS        -> rh.gs(CoreUiStrings.uel_delete_future_treatments)
        Action.EXPORT_SETTINGS                 -> rh.gs(CoreUiStrings.uel_export_settings)
        Action.IMPORT_SETTINGS                 -> rh.gs(CoreUiStrings.uel_import_settings)
        Action.SELECT_DIRECTORY                -> rh.gs(CoreUiStrings.uel_select_directory)
        Action.RESET_DATABASES                 -> rh.gs(CoreUiStrings.uel_reset_databases)
        Action.RESET_APS_RESULTS               -> rh.gs(CoreUiStrings.uel_reset_aps_results)
        Action.CLEANUP_DATABASES               -> rh.gs(CoreUiStrings.uel_cleanup_databases)
        Action.EXPORT_DATABASES                -> rh.gs(CoreUiStrings.uel_export_databases)
        Action.IMPORT_DATABASES                -> rh.gs(CoreUiStrings.uel_import_databases)
        Action.OTP_EXPORT                      -> rh.gs(CoreUiStrings.uel_otp_export)
        Action.OTP_RESET                       -> rh.gs(CoreUiStrings.uel_otp_reset)
        Action.EXPORT_CSV                      -> rh.gs(CoreUiStrings.uel_export_csv)
        Action.STOP_SMS                        -> rh.gs(CoreUiStrings.uel_stop_sms)
        Action.START_AAPS                      -> rh.gs(CoreUiStrings.uel_start_aaps)
        Action.EXIT_AAPS                       -> rh.gs(CoreUiStrings.uel_exit_aaps)
        Action.PLUGIN_ENABLED                  -> rh.gs(CoreUiStrings.uel_plugin_enabled)
        Action.PLUGIN_DISABLED                 -> rh.gs(CoreUiStrings.uel_plugin_disabled)
        Action.LOOP_CHANGE                     -> rh.gs(CoreUiStrings.uel_loop_change)
        Action.LOOP_REMOVED                    -> rh.gs(CoreUiStrings.uel_loop_removed)
        Action.RUNNING_MODE                    -> rh.gs(CoreUiStrings.uel_running_mode)
        Action.RUNNING_MODE_REMOVED            -> rh.gs(CoreUiStrings.uel_running_mode_removed)
        Action.RUNNING_MODE_UPDATED            -> rh.gs(CoreUiStrings.uel_running_mode_updarted)
        Action.NEW_INSULIN                     -> rh.gs(CoreUiStrings.uel_new_insulin)
        Action.STORE_INSULIN                   -> rh.gs(CoreUiStrings.uel_store_insulin)
        Action.INSULIN_REMOVED                 -> rh.gs(CoreUiStrings.uel_insulin_removed)
        Action.CHANGE_PUMP_INSULIN             -> rh.gs(CoreUiStrings.uel_change_pump_insulin)
        Action.CHANGE_INSULIN_CONCENTRATION    -> rh.gs(CoreUiStrings.uel_change_insulin_concentration)
        Action.SCENE_ACTIVATED                 -> rh.gs(CoreUiStrings.uel_scene_activated)
        Action.SCENE_DEACTIVATED               -> rh.gs(CoreUiStrings.uel_scene_deactivated)
        Action.SCENE_CHANGED                   -> rh.gs(CoreUiStrings.uel_scene_changed)
        Action.REMOTE_CONFIG_CHANGED           -> rh.gs(CoreUiStrings.uel_remote_config_changed)
        Action.UNKNOWN                         -> rh.gs(CoreUiStrings.unknown)
    }

    override fun translate(units: ValueWithUnit?): String = when (units) {
        is ValueWithUnit.Gram        -> rh.gs(CoreUiStrings.shortgram)
        is ValueWithUnit.Hour        -> rh.gs(InterfacesStrings.shorthour)
        is ValueWithUnit.Insulin     -> rh.gs(CoreUiStrings.insulin_unit_shortname)
        is ValueWithUnit.Mgdl        -> rh.gs(CoreUiStrings.mgdl)
        is ValueWithUnit.Minute      -> rh.gs(InterfacesStrings.shortminute)
        is ValueWithUnit.Mmoll       -> rh.gs(CoreUiStrings.mmol)
        is ValueWithUnit.Percent     -> rh.gs(CoreUiStrings.shortpercent)
        is ValueWithUnit.UnitPerHour -> rh.gs(InterfacesStrings.profile_ins_units_per_hour)
        else                         -> ""
    }

    override fun translate(meterType: TE.MeterType?): String = when (meterType) {
        TE.MeterType.FINGER -> rh.gs(CoreUiStrings.glucosetype_finger)
        TE.MeterType.SENSOR -> rh.gs(CoreUiStrings.glucosetype_sensor)
        TE.MeterType.MANUAL -> rh.gs(CoreUiStrings.manual)

        else                -> rh.gs(CoreUiStrings.unknown)
    }

    override fun translate(type: TE.Type?): String = when (type) {
        TE.Type.FINGER_STICK_BG_VALUE   -> rh.gs(CoreUiStrings.careportal_bgcheck)
        TE.Type.SNACK_BOLUS             -> rh.gs(CoreUiStrings.careportal_snackbolus)
        TE.Type.MEAL_BOLUS              -> rh.gs(CoreUiStrings.careportal_mealbolus)
        TE.Type.CORRECTION_BOLUS        -> rh.gs(CoreUiStrings.careportal_correctionbolus)
        TE.Type.CARBS_CORRECTION        -> rh.gs(CoreUiStrings.careportal_carbscorrection)
        TE.Type.BOLUS_WIZARD            -> rh.gs(CoreUiStrings.boluswizard)
        TE.Type.COMBO_BOLUS             -> rh.gs(CoreUiStrings.careportal_combobolus)
        TE.Type.ANNOUNCEMENT            -> rh.gs(CoreUiStrings.careportal_announcement)
        TE.Type.SETTINGS_EXPORT         -> rh.gs(CoreUiStrings.careportal_settings_export)
        TE.Type.NOTE                    -> rh.gs(CoreUiStrings.careportal_note)
        TE.Type.QUESTION                -> rh.gs(CoreUiStrings.careportal_question)
        TE.Type.EXERCISE                -> rh.gs(CoreUiStrings.careportal_exercise)
        TE.Type.CANNULA_CHANGE          -> rh.gs(CoreUiStrings.careportal_pump_site_change)
        TE.Type.PUMP_BATTERY_CHANGE     -> rh.gs(CoreUiStrings.pump_battery_change)
        TE.Type.SENSOR_STARTED          -> rh.gs(CoreUiStrings.careportal_cgmsensorstart)
        TE.Type.SENSOR_STOPPED          -> rh.gs(CoreUiStrings.careportal_cgm_sensor_stop)
        TE.Type.SENSOR_CHANGE           -> rh.gs(CoreUiStrings.cgm_sensor_insert)
        TE.Type.INSULIN_CHANGE          -> rh.gs(CoreUiStrings.careportal_insulin_cartridge_change)
        TE.Type.DAD_ALERT               -> rh.gs(CoreUiStrings.careportal_dad_alert)
        TE.Type.TEMPORARY_BASAL_START   -> rh.gs(CoreUiStrings.careportal_tempbasalstart)
        TE.Type.TEMPORARY_BASAL_END     -> rh.gs(CoreUiStrings.careportal_tempbasalend)
        TE.Type.PROFILE_SWITCH          -> rh.gs(CoreUiStrings.careportal_profileswitch)
        TE.Type.TEMPORARY_TARGET        -> rh.gs(CoreUiStrings.temporary_target)
        TE.Type.TEMPORARY_TARGET_CANCEL -> rh.gs(CoreUiStrings.careportal_temporarytargetcancel)
        TE.Type.APS_OFFLINE             -> rh.gs(CoreUiStrings.careportal_openapsoffline)
        TE.Type.NS_MBG                  -> rh.gs(CoreUiStrings.careportal_mbg)
        TE.Type.FALLING_ASLEEP          -> rh.gs(CoreUiStrings.careportal_falling_asleep)
        TE.Type.WAKING_UP               -> rh.gs(CoreUiStrings.careportal_waking_up)
        TE.Type.SICKNESS                -> rh.gs(CoreUiStrings.careportal_sickness)
        TE.Type.STRESS                  -> rh.gs(CoreUiStrings.careportal_stress)
        TE.Type.PRE_PERIOD              -> rh.gs(CoreUiStrings.careportal_pre_period)
        TE.Type.ALCOHOL                 -> rh.gs(CoreUiStrings.careportal_alcohol)
        TE.Type.CORTISONE               -> rh.gs(CoreUiStrings.careportal_cortisone)
        TE.Type.FEELING_LOW             -> rh.gs(CoreUiStrings.careportal_feeling_low)
        TE.Type.FEELING_HIGH            -> rh.gs(CoreUiStrings.careportal_feeling_high)
        TE.Type.NONE                    -> rh.gs(CoreUiStrings.unknown)

        else                            -> rh.gs(CoreUiStrings.unknown)
    }

    override fun translate(location: TE.Location?): String = rh.gs((location ?: TE.Location.NONE).textRef())

    override fun translate(arrow: TE.Arrow?): String = when (arrow) {
        TE.Arrow.UP         -> rh.gs(CoreUiStrings.arrow_up)
        TE.Arrow.UP_RIGHT   -> rh.gs(CoreUiStrings.arrow_up_right)
        TE.Arrow.RIGHT      -> rh.gs(CoreUiStrings.arrow_right)
        TE.Arrow.DOWN_RIGHT -> rh.gs(CoreUiStrings.arrow_down_right)
        TE.Arrow.DOWN       -> rh.gs(CoreUiStrings.arrow_down)
        TE.Arrow.DOWN_LEFT  -> rh.gs(CoreUiStrings.arrow_down_left)
        TE.Arrow.LEFT       -> rh.gs(CoreUiStrings.arrow_left)
        TE.Arrow.UP_LEFT    -> rh.gs(CoreUiStrings.arrow_up_left)
        TE.Arrow.CENTER     -> rh.gs(CoreUiStrings.arrow_center)
        TE.Arrow.NONE       -> rh.gs(CoreUiStrings.unknown)
        else                -> rh.gs(CoreUiStrings.unknown)
    }

    override fun translate(reason: TT.Reason?): String = when (reason) {
        TT.Reason.CUSTOM       -> rh.gs(CoreUiStrings.custom)
        TT.Reason.HYPOGLYCEMIA -> rh.gs(CoreUiStrings.hypo)
        TT.Reason.EATING_SOON  -> rh.gs(CoreUiStrings.eatingsoon)
        TT.Reason.ACTIVITY     -> rh.gs(CoreUiStrings.activity)
        TT.Reason.AUTOMATION   -> rh.gs(CoreUiStrings.automation)
        TT.Reason.WEAR         -> rh.gs(CoreUiStrings.wear)

        else                   -> rh.gs(CoreUiStrings.unknown)
    }

    override fun translate(mode: RM.Mode?): String = when (mode) {
        RM.Mode.DISABLED_LOOP     -> rh.gs(CoreUiStrings.disabled_loop)
        RM.Mode.OPEN_LOOP         -> rh.gs(CoreUiStrings.openloop)
        RM.Mode.CLOSED_LOOP       -> rh.gs(CoreUiStrings.closedloop)
        RM.Mode.CLOSED_LOOP_LGS   -> rh.gs(CoreUiStrings.lowglucosesuspend)
        RM.Mode.SUPER_BOLUS       -> rh.gs(CoreUiStrings.superbolus)
        RM.Mode.DISCONNECTED_PUMP -> rh.gs(InterfacesStrings.pump_disconnected)
        RM.Mode.SUSPENDED_BY_PUMP -> rh.gs(CoreUiStrings.pump_suspended)
        RM.Mode.SUSPENDED_BY_USER -> rh.gs(InterfacesStrings.loopsuspended)
        RM.Mode.SUSPENDED_BY_DST  -> rh.gs(CoreUiStrings.loop_suspended_by_dst)
        RM.Mode.RESUME            -> rh.gs(CoreUiStrings.resumeloop)
        null                      -> ""
    }

    override fun translate(source: LogSource): String = when (source) {
        Sources.Automation     -> rh.gs(CoreUiStrings.automation)
        Sources.SettingsExport -> rh.gs(CoreUiStrings.settingsexport)
        Sources.Autotune       -> rh.gs(CoreUiStrings.autotune)
        Sources.Loop           -> rh.gs(CoreUiStrings.loop)
        Sources.NSClient       -> rh.gs(CoreUiStrings.ns)
        Sources.Pump           -> rh.gs(CoreUiStrings.pump)
        Sources.SMS            -> rh.gs(CoreUiStrings.sms)
        Sources.Wear           -> rh.gs(CoreUiStrings.wear)
        Sources.Unknown        -> rh.gs(CoreUiStrings.unknown)

        else                   -> source.name
    }
}
