package app.aaps.core.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.SyncChannel
import app.aaps.core.keys.interfaces.SyncDirection
import app.aaps.core.keys.interfaces.SyncSpec

enum class StringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true,
    override val sync: SyncSpec? = null
) : StringNonPreferenceKey {

    QuickWizard(key = "QuickWizard", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    WearCwfWatchfaceName(key = "wear_cwf_watchface_name", defaultValue = ""),
    WearCwfAuthorVersion(key = "wear_cwf_author_version", defaultValue = ""),
    WearCwfFileName(key = "wear_cwf_filename", defaultValue = ""),
    // Short lived caches of what is in flight to the pump, and deliberately NOT exportable: they
    // belong to this install and this pump, and another phone's pending boluses landing here would be
    // matched against this pump's history. They still survive a restart - that is the preference
    // store, which `exportable` has nothing to do with.
    BolusInfoStorage(key = "key_bolus_storage", defaultValue = "", exportable = false),
    /**
     * Which pump this phone is currently paired with. NOT exportable, and this is the flag that
     * decides whether a pump keeps delivering after an import.
     *
     * `PumpSyncImplementation.verifyPumpIdentification` compares these two against the live pump.
     * They are core-enum keys owned by no plugin, so an owner-based rule classifies them as ordinary
     * settings and would write them even when the user asked to keep their pump configuration. The
     * live pump then fails the comparison and the import calls `connectNewPump()`, which writes a
     * stop for the running temporary basal AND the running extended bolus and clears the identity -
     * on a healthy, unchanged pump.
     *
     * Restoring them from a file can never be right: they describe the hardware in this user's hand,
     * which the file cannot know about.
     */
    ActivePumpType(key = "active_pump_type", defaultValue = "", exportable = false),
    ActivePumpSerialNumber(key = "active_pump_serial_number", defaultValue = "", exportable = false),
    SmsOtpSecret("smscommunicator_otp_secret", defaultValue = ""),
    TotalBaseBasal("TBB", defaultValue = "10.00"),
    // New key names because the format changed from XStream XML to JSON. Renaming rather than
    // detecting the old format means the new code simply finds nothing and starts empty, instead of
    // parsing hostile-shaped input in the path that records delivered insulin. The old
    // `pump_sync_storage_bolus` / `pump_sync_storage_tbr` values are left behind as orphans for the
    // import trash sweep (4.1 decision 4) to remove.
    // Not exportable, for the same reason as BolusInfoStorage above.
    PumpCommonBolusStorage(key = "pump_sync_storage_bolus_json", defaultValue = "", exportable = false),
    PumpCommonTbrStorage(key = "pump_sync_storage_tbr_json", defaultValue = "", exportable = false),
    TempTargetPresets(key = "temp_target_presets", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    SceneDefinitions(key = "scene_definitions", defaultValue = "[]", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    /**
     * WHICH scene is running right now, as opposed to [SceneDefinitions] above, which is the list the
     * user configured. The definitions are a setting and travel with an export; this is runtime
     * state and does not - it is published on the hot channel (`RunningConfiguration.hotKeys`), and
     * another phone's "currently active" is meaningless here.
     */
    ActiveScene(key = "active_scene", defaultValue = "", exportable = false),
    /**
     * The running "time to eat" timer (`EatReminder`), as JSON, or empty. Runtime state like [ActiveScene]: kept
     * so the timer survives a restart, published on the hot channel so clients show it, never exported.
     */
    EatReminder(key = "eat_reminder", defaultValue = "", exportable = false),
    /**
     * On a client: how the master's BG source takes calibrations, the name of a `CalibrationMode`, or empty from an
     * older master. Sent by the master in the cold running configuration, so the client offers Calibration when the
     * master would take it. Never exported: it belongs to the master.
     */
    MasterCalibrationMode(key = "master_calibration_mode", defaultValue = "", exportable = false),

    /** On a client: the pump of the master with its limits (`SentPumpModel`), as JSON. Blank from an older master. */
    MasterPumpModel(key = "master_pump_model", defaultValue = "", exportable = false),

    // Whole local profile list as one JSON document: {"lastChange": <ms>, "profiles": [ … ]}.
    // One key means one atomic apply and one last-writer-wins unit, which is what makes the profile
    // list safe to sync. The older per-profile keys (ProfileComposedStringKey / ProfileComposedBooleanKey /
    // ProfileIntKey.AmountOfProfiles) are still read as a fallback and are deliberately NOT deleted, so a
    // downgrade to an older build still finds its profiles. See ProfileRepositoryImpl.
    LocalProfileData(key = "local_profile_data", defaultValue = "", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),

    // Standalone Automation runtime. In core/keys (not the automation module) so the client→master
    // sync publisher/receiver in :plugins:sync can observe it without an inter-module dependency.
    AutomationEvents(key = "AUTOMATION_EVENTS", defaultValue = "", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    QuickLaunchActions(key = "quick_launch_actions", defaultValue = "[{\"type\":\"wizard\"},{\"type\":\"quick_launch_config\"}]"),
    InsulinConfiguration("insulin_configuration", "{}", sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ComposeGraphConfig("compose_graphconfig", ""),
    // The tab the Statistics screen opens on: the last one used (per-device UI state, not a user-facing preference)
    StatsTab(key = "stats_tab", defaultValue = "", exportable = false),
    // The last searches made in the overview search bar, newest first, as a JSON array of strings.
    // Per-device UI state like [StatsTab]: not exported and not synced, so a shared backup does not carry it.
    SearchHistory(key = "search_history", defaultValue = "[]", exportable = false),

    // Synthetic mirror of the active plugin per single-select category (value = plugin pluginId, defaults to
    // javaClass.simpleName). Bidirectional for APS/SENSITIVITY/SMOOTHING/CALIBRATION (a client may switch the
    // master's selection, gated on master reachability); generated-only for PUMP/BGSOURCE.
    // exportable=false: regenerated on start from ConfigBuilderEnabled (which carries selection in backups).
    // Reached only via ConfigBuilderImpl.activePluginKey(PluginType) (the exhaustive-when SSOT).
    ActivePluginAps("active_plugin_aps", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginSensitivity("active_plugin_sensitivity", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginSmoothing("active_plugin_smoothing", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginCalibration("active_plugin_calibration", "", exportable = false, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    ActivePluginPump("active_plugin_pump", "", exportable = false),
    ActivePluginBgSource("active_plugin_bgsource", "", exportable = false),

    // The CGM app catalog fetched from the versions branch, kept while it is newer than the bundled one. Downloaded
    // data, not a setting, so not exportable: another phone fetches its own.
    CgmAppCatalog(key = "cgm_app_catalog", defaultValue = "", exportable = false),
    NotificationReaderDedupState(key = "notification_reader_dedup_state", defaultValue = ""),

    // Google Drive settings (internal, no preferences UI)
    @Deprecated("fix")
    GoogleDriveStorageType(key = "google_drive_storage_type", defaultValue = "local"),
    GoogleDriveFolderId(key = "google_drive_folder_id", defaultValue = ""),
    GoogleDriveRefreshToken(key = "google_drive_refresh_token", defaultValue = ""),

    // NSCv3 client-control pairing (excluded from export — secrets / monotonic state)
    NsClientControlAuthorizedClients(key = "nsclient_control_authorized_clients", defaultValue = "[]", exportable = false),
    NsClientControlOwnInstallId(key = "nsclient_control_own_install_id", defaultValue = "", exportable = false),
    NsClientControlMasterInstallId(key = "nsclient_control_master_install_id", defaultValue = "", exportable = false),
    NsClientControlClientId(key = "nsclient_control_client_id", defaultValue = "", exportable = false),
    NsClientControlMasterSecretEnc(key = "nsclient_control_master_secret_enc", defaultValue = "", exportable = false),
    // Client: this phone's role on the master (ClientRole name), read from the master's roster. Empty = not known
    // yet (just paired); the client then shows as little as ReadOnly until the roster arrives. Cleared on unpair.
    NsClientControlRole(key = "nsclient_control_role", defaultValue = "", exportable = false),
    // Client: the secret before the key exchange replaced it, wrapped like the current one. Kept only to check answers
    // the master signed before it took the new secret; dropped at the first answer signed with the new one.
    NsClientControlPreviousSecretEnc(key = "nsclient_control_previous_secret_enc", defaultValue = "", exportable = false),
    // Client: the key exchange started by the last hello. The public key (not secret) and the private key, wrapped.
    NsClientControlKeyExchangePublic(key = "nsclient_control_key_exchange_public", defaultValue = "", exportable = false),
    NsClientControlKeyExchangePrivateEnc(key = "nsclient_control_key_exchange_private_enc", defaultValue = "", exportable = false),
    // Master: its key for signing the settings docs (MasterSigningKey). The public key (not secret) and the private key,
    // wrapped. Not exported: a new phone makes its own, and its clients pair again anyway.
    NsClientControlSigningPublic(key = "nsclient_control_signing_public", defaultValue = "", exportable = false),
    NsClientControlSigningPrivateEnc(key = "nsclient_control_signing_private_enc", defaultValue = "", exportable = false),
    // Client: the master's public key for its settings docs (MasterDocVerifier), from a pong or the QR code, and the
    // Nightscout address it belongs to: with another address it is not used.
    NsClientControlMasterSigningKey(key = "nsclient_control_master_signing_key", defaultValue = "", exportable = false),
    NsClientControlMasterSigningKeyUrl(key = "nsclient_control_master_signing_key_url", defaultValue = "", exportable = false),
    // The alerts the user silenced, and until when (Alerts). The key keeps its first name. Kept so a restart does not ring them before
    // the silence ends. Not exportable: the alerts belong to this install and its pump.
    AlertSilences(key = "pump_alert_silences", defaultValue = "[]", exportable = false),
    // What the user chose for each kind of alert on this phone (Alerts): Silent or Off by kind id, Ring is not stored.
    // Exported with this phone's settings; not synced, because each phone decides whether it rings.
    AlertChoices(key = "alert_choices", defaultValue = "{}", exportable = true),
    // The alert kinds paused on this phone (Alerts.pause), kind id to the end of the pause. Not exportable and not
    // synced: a pause belongs to this phone and this moment.
    AlertPauses(key = "alert_pauses", defaultValue = "{}", exportable = false),
    // The sound the user chose for each kind of alert on this phone (Alerts.setSound), by kind id. Exported with this
    // phone's settings; not synced, because each phone decides how it rings.
    AlertSounds(key = "alert_sounds", defaultValue = "{}", exportable = true),
    // The BG alarms dismissed on every phone, until they may ring again (SharedSilence), a JSON list. The master
    // writes it and sends it in its hot status doc; a client keeps the master's copy. Not exported: it belongs to
    // this moment.
    AlertSharedSilences(key = "alert_shared_silences", defaultValue = "[]", exportable = false),
    // The alerts booked to ring at a time (Alerts.schedule), so one booked before the process ended still rings. Not
    // exportable: a booking belongs to this phone and this moment.
    AlertBookings(key = "alert_bookings", defaultValue = "[]", exportable = false),
    // The user's own BG rules (BgAlarmRules), a JSON list. One list for every phone, so Dismiss is for the same
    // alarm on each of them (step 2f): set on the master or by an Admin client (Bidirectional, the master decides last
    // writer wins) and synced to every phone; exported with the master's settings. Empty: never set, so the default
    // rules (`BgAlarmRules.DEFAULT`, decided 2026-11-26); "[]" is a list the user emptied, which stays empty.
    BgAlarmRules(key = "bg_alarm_rules", defaultValue = "", exportable = true, sync = SyncSpec(SyncChannel.Cold, SyncDirection.Bidirectional)),
    // The optional permissions the user declined with "Not now" on this phone (PermissionGroup.optional), the
    // permission names one per line. Such a one no longer opens the permissions sheet by itself. Not exportable and not
    // synced: a permission belongs to this phone.
    PermissionsDeclined(key = "permissions_declined", defaultValue = "", exportable = false),
    // NFC Commands plugin: registered tags (uid, name, command chain) as one JSON array.
    NfcCreatedTags(key = "nfccommunicator_created_tags_v1", defaultValue = "[]"),
    // NFC Commands plugin: rolling interaction history (scan/write/manual log), not user configuration.
    // Excluded from export: it is device-local activity history, not a setting to carry between devices.
    NfcLog(key = "nfccommunicator_log_v1", defaultValue = "[]", exportable = false),

}
