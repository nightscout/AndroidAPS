package app.aaps.core.ui.compose.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementCategory
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.icons.IcActivity
import app.aaps.core.ui.compose.icons.IcAnnouncement
import app.aaps.core.ui.compose.icons.IcAs
import app.aaps.core.ui.compose.icons.IcAutomation
import app.aaps.core.ui.compose.icons.IcBgCheck
import app.aaps.core.ui.compose.icons.IcBolus
import app.aaps.core.ui.compose.icons.IcCalculator
import app.aaps.core.ui.compose.icons.IcCalibration
import app.aaps.core.ui.compose.icons.IcCannulaChange
import app.aaps.core.ui.compose.icons.IcCarbs
import app.aaps.core.ui.compose.icons.IcCgmInsert
import app.aaps.core.ui.compose.icons.IcClinicalNotes
import app.aaps.core.ui.compose.icons.IcExtendedBolus
import app.aaps.core.ui.compose.icons.IcGenericCgm
import app.aaps.core.ui.compose.icons.IcHistory
import app.aaps.core.ui.compose.icons.IcLoopClosed
import app.aaps.core.ui.compose.icons.IcNote
import app.aaps.core.ui.compose.icons.IcPluginAutomation
import app.aaps.core.ui.compose.icons.IcPluginConfigBuilder
import app.aaps.core.ui.compose.icons.IcPluginFood
import app.aaps.core.ui.compose.icons.IcPluginInsulin
import app.aaps.core.ui.compose.icons.IcPluginMaintenance
import app.aaps.core.ui.compose.icons.IcPluginNfc
import app.aaps.core.ui.compose.icons.IcProfile
import app.aaps.core.ui.compose.icons.IcPumpBattery
import app.aaps.core.ui.compose.icons.IcPatchPump
import app.aaps.core.ui.compose.icons.IcPumpCartridge
import app.aaps.core.ui.compose.icons.IcQuestion
import app.aaps.core.ui.compose.icons.IcQuickwizard
import app.aaps.core.ui.compose.icons.IcSetupWizard
import app.aaps.core.ui.compose.icons.IcSiteRotation
import app.aaps.core.ui.compose.icons.IcSmb
import app.aaps.core.ui.compose.icons.IcStats
import app.aaps.core.ui.compose.icons.IcTbrHigh
import app.aaps.core.ui.compose.icons.IcTtHigh
import app.aaps.core.ui.compose.icons.IcUserOptions
import app.aaps.core.ui.compose.icons.Pump

/**
 * Extension functions providing the visual identity for each [ElementType].
 * Single source of truth for icon, color, label, and description.
 */

@Composable
fun ElementType.color(): Color = color(AapsTheme.elementColors)

/** The colour of this element in the colour set [c]: for code that cannot read the theme, such as the widgets. */
fun ElementType.color(c: ElementColors): Color = when (this) {
    ElementType.INSULIN,
    ElementType.TREATMENT,
    ElementType.FILL                    -> c.insulin

    ElementType.CARBS                   -> c.carbs
    ElementType.BOLUS_WIZARD            -> c.bolusWizard
    ElementType.QUICK_WIZARD,
    ElementType.QUICK_WIZARD_MANAGEMENT -> c.quickWizard

    ElementType.FOOD_MANAGEMENT         -> c.carbs

    ElementType.CGM                     -> c.cgmDex
    ElementType.CALIBRATION             -> c.calibration
    ElementType.INSULIN_MANAGEMENT      -> c.insulin

    ElementType.PROFILE_MANAGEMENT      -> c.profileSwitch

    ElementType.TEMP_TARGET_MANAGEMENT  -> c.tempTarget

    ElementType.BG_CHECK                -> c.bgCheck
    ElementType.NOTE                    -> c.note
    ElementType.EXERCISE                -> c.exercise
    ElementType.QUESTION                -> c.question
    ElementType.ANNOUNCEMENT            -> c.announcement

    ElementType.SENSOR_INSERT,
    ElementType.BATTERY_CHANGE,
    ElementType.CANNULA_CHANGE,
    ElementType.PATCH_CHANGE            -> c.deviceMaintenance

    ElementType.SITE_ROTATION           -> c.siteRotation
    ElementType.TEMP_BASAL              -> c.tempBasal
    ElementType.EXTENDED_BOLUS          -> c.extendedBolus
    ElementType.AUTOMATION,
    ElementType.AUTOMATION_MANAGEMENT   -> c.automation

    ElementType.PUMP                    -> c.pump
    ElementType.SETTINGS,
    ElementType.QUICK_LAUNCH_CONFIG     -> c.settings
    ElementType.NFC                     -> c.nfc

    ElementType.TREATMENTS              -> c.treatments
    ElementType.STATISTICS,
    ElementType.TDD_CYCLE_PATTERN       -> c.statistics

    ElementType.PROFILE_HELPER          -> c.profileSwitch
    ElementType.HISTORY_BROWSER,
    ElementType.SETUP_WIZARD,
    ElementType.MAINTENANCE,
    ElementType.CONFIGURATION           -> c.navigation

    ElementType.ABOUT                   -> c.aaps

    ElementType.COB                     -> c.cob
    ElementType.SENSITIVITY             -> c.sensitivity
    ElementType.SCENE,
    ElementType.SCENE_MANAGEMENT        -> c.scene

    ElementType.AUTHORIZED_CLIENTS,
    ElementType.PAIR_WITH_MASTER        -> c.navigation

    ElementType.RUNNING_MODE            -> c.runningMode
    ElementType.USER_ENTRY              -> c.userEntry
    ElementType.LOOP                    -> c.loop
    ElementType.AAPS                    -> c.aaps
    ElementType.EXIT                    -> c.navigation
}

fun ElementType.icon(): ImageVector = when (this) {
    ElementType.INSULIN                 -> IcBolus
    ElementType.CARBS                   -> IcCarbs
    ElementType.BOLUS_WIZARD            -> IcCalculator
    ElementType.QUICK_WIZARD,
    ElementType.QUICK_WIZARD_MANAGEMENT -> IcQuickwizard

    ElementType.FOOD_MANAGEMENT         -> IcPluginFood

    ElementType.TREATMENT               -> Icons.Default.Add
    ElementType.CGM                     -> IcGenericCgm
    ElementType.CALIBRATION             -> IcCalibration
    ElementType.INSULIN_MANAGEMENT      -> IcPluginInsulin

    ElementType.PROFILE_MANAGEMENT      -> IcProfile

    ElementType.TEMP_TARGET_MANAGEMENT  -> IcTtHigh

    ElementType.BG_CHECK                -> IcBgCheck
    ElementType.NOTE                    -> IcNote
    ElementType.EXERCISE                -> IcActivity
    ElementType.QUESTION                -> IcQuestion
    ElementType.ANNOUNCEMENT            -> IcAnnouncement
    ElementType.SENSOR_INSERT           -> IcCgmInsert
    ElementType.BATTERY_CHANGE          -> IcPumpBattery
    ElementType.CANNULA_CHANGE          -> IcCannulaChange
    ElementType.FILL                    -> IcPumpCartridge
    ElementType.PATCH_CHANGE            -> IcPatchPump
    ElementType.SITE_ROTATION           -> IcSiteRotation
    ElementType.TEMP_BASAL              -> IcTbrHigh
    ElementType.EXTENDED_BOLUS          -> IcExtendedBolus
    ElementType.AUTOMATION,
    ElementType.AUTOMATION_MANAGEMENT   -> IcPluginAutomation

    ElementType.PUMP                    -> Pump
    ElementType.NFC                     -> IcPluginNfc
    ElementType.SETTINGS                -> Icons.Default.Settings
    ElementType.QUICK_LAUNCH_CONFIG     -> Icons.Default.Settings
    ElementType.TREATMENTS              -> IcClinicalNotes
    ElementType.STATISTICS,
    ElementType.TDD_CYCLE_PATTERN       -> IcStats

    ElementType.PROFILE_HELPER          -> IcProfile
    ElementType.HISTORY_BROWSER         -> IcHistory
    ElementType.SETUP_WIZARD            -> IcSetupWizard
    ElementType.MAINTENANCE             -> IcPluginMaintenance
    ElementType.CONFIGURATION           -> IcPluginConfigBuilder
    ElementType.ABOUT                   -> Icons.Default.Info
    ElementType.COB                     -> IcCarbs
    ElementType.SENSITIVITY             -> IcAs
    ElementType.SCENE,
    ElementType.SCENE_MANAGEMENT        -> IcAutomation  // TODO: create dedicated scene icon
    ElementType.AUTHORIZED_CLIENTS,
    ElementType.PAIR_WITH_MASTER        -> Icons.Default.Devices

    ElementType.RUNNING_MODE            -> IcLoopClosed
    ElementType.USER_ENTRY              -> IcUserOptions
    ElementType.LOOP                    -> IcLoopClosed
    ElementType.AAPS                    -> IcSmb
    ElementType.EXIT                    -> Icons.AutoMirrored.Filled.ExitToApp
}

fun ElementCategory.label(): TextRef? = when (this) {
    ElementCategory.TREATMENT  -> CoreUiStrings.overview_treatment_label
    ElementCategory.CGM        -> CoreUiStrings.cgm
    ElementCategory.MANAGEMENT -> CoreUiStrings.manage
    ElementCategory.CAREPORTAL -> CoreUiStrings.careportal
    ElementCategory.DEVICE     -> CoreUiStrings.device_maintenance
    ElementCategory.BASAL      -> CoreUiStrings.basal
    ElementCategory.SYSTEM,
    ElementCategory.NAVIGATION,
    ElementCategory.INTERNAL   -> null
}

fun ElementType.label(): TextRef? = when (this) {
    ElementType.INSULIN                 -> CoreUiStrings.overview_insulin_label
    ElementType.CARBS                   -> InterfacesStrings.carbs
    ElementType.BOLUS_WIZARD            -> CoreUiStrings.boluswizard
    ElementType.QUICK_WIZARD            -> null // dynamic label
    ElementType.QUICK_WIZARD_MANAGEMENT -> CoreUiStrings.quickwizard_managemnt
    ElementType.FOOD_MANAGEMENT         -> CoreUiStrings.food_management
    ElementType.TREATMENT               -> CoreUiStrings.overview_treatment_label
    ElementType.CGM                     -> CoreUiStrings.cgm
    ElementType.CALIBRATION             -> CoreUiStrings.calibration
    ElementType.INSULIN_MANAGEMENT      -> CoreUiStrings.insulin_management
    ElementType.PROFILE_MANAGEMENT      -> CoreUiStrings.profile_management
    ElementType.TEMP_TARGET_MANAGEMENT  -> CoreUiStrings.temp_target_management
    ElementType.BG_CHECK                -> CoreUiStrings.careportal_bgcheck
    ElementType.NOTE                    -> CoreUiStrings.careportal_note
    ElementType.EXERCISE                -> CoreUiStrings.careportal_exercise
    ElementType.QUESTION                -> CoreUiStrings.careportal_question
    ElementType.ANNOUNCEMENT            -> CoreUiStrings.careportal_announcement
    ElementType.SENSOR_INSERT           -> CoreUiStrings.cgm_sensor_insert
    ElementType.BATTERY_CHANGE          -> CoreUiStrings.pump_battery_change
    ElementType.CANNULA_CHANGE          -> CoreUiStrings.careportal_pump_site_change
    ElementType.FILL                    -> CoreUiStrings.prime_fill
    ElementType.PATCH_CHANGE            -> CoreUiStrings.patch_change
    ElementType.SITE_ROTATION           -> CoreUiStrings.site_rotation
    ElementType.TEMP_BASAL              -> CoreUiStrings.temp_basal
    ElementType.EXTENDED_BOLUS          -> CoreUiStrings.extended_bolus
    ElementType.AUTOMATION              -> null // dynamic label
    ElementType.AUTOMATION_MANAGEMENT   -> CoreUiStrings.automation
    ElementType.PUMP                    -> CoreUiStrings.pump
    ElementType.NFC                     -> CoreUiStrings.nfccommands
    ElementType.SETTINGS                -> CoreUiStrings.settings
    ElementType.QUICK_LAUNCH_CONFIG     -> CoreUiStrings.quick_launch_configure
    ElementType.TREATMENTS              -> CoreUiStrings.treatments_history
    ElementType.STATISTICS              -> CoreUiStrings.statistics
    ElementType.TDD_CYCLE_PATTERN       -> CoreUiStrings.tdd_cycle_pattern
    ElementType.PROFILE_HELPER          -> CoreUiStrings.nav_profile_helper
    ElementType.HISTORY_BROWSER         -> CoreUiStrings.nav_history_browser
    ElementType.SETUP_WIZARD            -> CoreUiStrings.nav_setupwizard
    ElementType.MAINTENANCE             -> CoreUiStrings.maintenance
    ElementType.CONFIGURATION           -> CoreUiStrings.nav_configuration
    ElementType.ABOUT                   -> CoreUiStrings.nav_about
    ElementType.COB                     -> CoreUiStrings.cob
    ElementType.SENSITIVITY             -> CoreUiStrings.sensitivity
    ElementType.SCENE                   -> null // dynamic label
    ElementType.SCENE_MANAGEMENT        -> CoreUiStrings.scene_management
    ElementType.AUTHORIZED_CLIENTS      -> CoreUiStrings.authorized_clients_manage_label
    ElementType.PAIR_WITH_MASTER        -> CoreUiStrings.pair_with_master_manage_label
    ElementType.RUNNING_MODE            -> CoreUiStrings.running_mode
    ElementType.USER_ENTRY              -> CoreUiStrings.user_entry
    ElementType.LOOP                    -> CoreUiStrings.loop
    ElementType.AAPS                    -> CoreUiStrings.aaps
    ElementType.EXIT                    -> CoreUiStrings.nav_exit
}

fun ElementType.description(): TextRef? = when (this) {
    ElementType.INSULIN                 -> CoreUiStrings.treatment_insulin_desc
    ElementType.CARBS                   -> CoreUiStrings.treatment_carbs_desc
    ElementType.BOLUS_WIZARD            -> CoreUiStrings.treatment_calculator_desc
    ElementType.TREATMENT               -> CoreUiStrings.treatment_desc
    ElementType.INSULIN_MANAGEMENT      -> CoreUiStrings.manage_insulin_desc
    ElementType.PROFILE_MANAGEMENT      -> CoreUiStrings.manage_profile_desc
    ElementType.TEMP_TARGET_MANAGEMENT  -> CoreUiStrings.manage_temp_target_desc
    ElementType.QUICK_WIZARD_MANAGEMENT -> CoreUiStrings.manage_quickwizard_desc
    ElementType.FOOD_MANAGEMENT         -> CoreUiStrings.manage_food_desc

    ElementType.TEMP_BASAL              -> CoreUiStrings.manage_temp_basal_desc
    ElementType.EXTENDED_BOLUS          -> CoreUiStrings.manage_extended_bolus_desc
    ElementType.SITE_ROTATION           -> CoreUiStrings.manage_site_rotation_desc
    ElementType.NOTE                    -> CoreUiStrings.treatment_note_desc
    ElementType.QUESTION                -> CoreUiStrings.treatment_question_desc
    ElementType.CGM                     -> CoreUiStrings.treatment_cgm_desc

    ElementType.CALIBRATION             -> CoreUiStrings.treatment_calibration_desc
    ElementType.BG_CHECK                -> CoreUiStrings.treatment_bg_check_desc
    ElementType.EXERCISE                -> CoreUiStrings.treatment_exercise_desc
    ElementType.ANNOUNCEMENT            -> CoreUiStrings.treatment_announcement_desc
    ElementType.SENSOR_INSERT           -> CoreUiStrings.treatment_sensor_insert_desc
    ElementType.BATTERY_CHANGE          -> CoreUiStrings.treatment_battery_change_desc
    ElementType.CANNULA_CHANGE          -> CoreUiStrings.treatment_cannula_change_desc
    ElementType.FILL                    -> CoreUiStrings.treatment_fill_desc
    ElementType.PATCH_CHANGE            -> CoreUiStrings.treatment_patch_change_desc
    ElementType.TREATMENTS              -> CoreUiStrings.treatments_desc
    ElementType.STATISTICS              -> CoreUiStrings.statistics_desc
    ElementType.TDD_CYCLE_PATTERN       -> CoreUiStrings.tdd_cycle_pattern_desc
    ElementType.PROFILE_HELPER          -> CoreUiStrings.nav_profile_helper_desc
    ElementType.HISTORY_BROWSER         -> CoreUiStrings.nav_history_browser_desc
    ElementType.SETUP_WIZARD            -> CoreUiStrings.nav_setupwizard_desc
    ElementType.MAINTENANCE             -> CoreUiStrings.description_maintenance
    ElementType.CONFIGURATION           -> CoreUiStrings.nav_configuration_desc
    ElementType.ABOUT                   -> CoreUiStrings.nav_about_desc
    ElementType.QUICK_LAUNCH_CONFIG     -> CoreUiStrings.quick_launch_configure_desc
    ElementType.SCENE                   -> CoreUiStrings.scene_desc
    ElementType.SCENE_MANAGEMENT        -> CoreUiStrings.scene_management_desc
    ElementType.AUTOMATION_MANAGEMENT   -> CoreUiStrings.automation_management_desc
    ElementType.AUTHORIZED_CLIENTS      -> CoreUiStrings.authorized_clients_manage_desc
    ElementType.PAIR_WITH_MASTER        -> CoreUiStrings.pair_with_master_manage_desc
    ElementType.NFC                     -> CoreUiStrings.description_nfc_communicator
    ElementType.RUNNING_MODE            -> CoreUiStrings.running_mode_desc
    ElementType.QUICK_WIZARD,
    ElementType.AUTOMATION,
    ElementType.PUMP,
    ElementType.SETTINGS,
    ElementType.COB,
    ElementType.SENSITIVITY,
    ElementType.USER_ENTRY,
    ElementType.LOOP,
    ElementType.AAPS,
    ElementType.EXIT                    -> null
}
