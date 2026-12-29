package app.aaps.core.keys

import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey

@Suppress("SpellCheckingInspection")
enum class BooleanNonKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val exportable: Boolean = true
) : BooleanNonPreferenceKey {

    GeneralSetupWizardProcessed("startupwizard_processed", false),
    SetupWizardIUnderstand("I_understand", false),
    ObjectivesLoopUsed("ObjectivesLoopUsed", false),
    ObjectivesScaleUsed("ObjectivesScaleUsed", false),
    ObjectivesPumpStatusIsAvailableInNS("ObjectivespumpStatusIsAvailableInNS", false),
    ObjectivesBgIsAvailableInNs("ObjectivesbgIsAvailableInNS", false),
    ObjectivesProfileSwitchUsed("ObjectivesProfileSwitchUsed", false),
    ObjectivesDisconnectUsed("ObjectivesDisconnectUsed", false),
    ObjectivesReconnectUsed("ObjectivesReconnectUsed", false),
    ObjectivesTempTargetUsed("ObjectivesTempTargetUsed", false),
    AutosensUsedOnMainPhone("used_autosens_on_main_phone", false),

    // Client: AAPS on the master reads the sensor itself, so no other app gives it the readings. The master sends it in
    // its cold settings doc. Only a copy of the master's state, so it is not exported.
    MasterReadsSensor("master_reads_sensor", false, exportable = false),

    // Wizard toggle states (persisted across restarts, not user-facing preferences)
    WizardIncludeCob("wizard_include_cob", false),
    WizardIncludeTrend("wizard_include_trend_bg", false),

    // Export destination settings (managed by ExportOptionsDialog, no preferences UI)
    ExportAllCloudEnabled("export_all_cloud_enabled", false),
    ExportLogEmailEnabled("export_log_email_enabled", true),
    ExportLogCloudEnabled("export_log_cloud_enabled", false),
    ExportSettingsLocalEnabled("export_settings_local_enabled", true),
    ExportSettingsCloudEnabled("export_settings_cloud_enabled", false),
    ExportCsvLocalEnabled("export_csv_local_enabled", true),
    ExportCsvCloudEnabled("export_csv_cloud_enabled", false),

    AllowHardwarePump("allow_hardware_pump", false),

    // Sort of the food list (no preferences UI): false = the newest first, true = A to Z
    FoodSortByName("food_sort_by_name", false),

    // Unit of the food energy on the screen (no preferences UI): false = kJ, true = kcal. Foods keep kJ.
    FoodEnergyInKcal("food_energy_in_kcal", false),

    // Set (committed) right before a startup VACUUM and cleared after it finishes. If it is still
    // set on the next launch, the previous VACUUM died below the JVM (native abort / OOM) — used to
    // break the boot-crash loop. Transient device state, not a user setting → not exportable.
    VacuumInProgress("vacuum_in_progress", false, exportable = false),

    // The one card that says AAPS has its own BG alarms now, shown once after the update (`_docs/ALARMS.md`, step 2).
    BgAlarmsIntroShown("bg_alarms_intro_shown", false, exportable = false),

    // Client: the pairing secret has been replaced by the key exchange in the hello. Until then the client sends a hello
    // with a key on each connection, which is also how a phone paired from a QR code says hello at all. Belongs to the
    // pairing.
    NsClientControlSecretReplaced("nsclient_control_secret_replaced", false, exportable = false),

    // The user has read the notice about how AAPS now uses Nightscout (a master only uploads). Exported with the
    // settings, so a new phone set up from them does not show it again.
    NsClientSyncChangeNoticeShown("nsclient_sync_change_notice_shown", false),
}