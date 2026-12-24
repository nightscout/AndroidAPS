package app.aaps.core.interfaces.maintenance

import app.aaps.core.interfaces.rx.weardata.CwfData

/** Where to send the export. */
enum class ExportDestination {

    LOCAL, CLOUD, BOTH
}

/**
 * Snapshot of the current export-options configuration.
 * Read once, then used to drive UI labels and export routing.
 */
data class ExportConfig(
    val isCloudActive: Boolean,
    val isCloudError: Boolean,
    val hasCloudCredentials: Boolean,
    val settingsLocal: Boolean,
    val settingsCloud: Boolean,
    val logEmail: Boolean,
    val logCloud: Boolean,
    val csvLocal: Boolean,
    val csvCloud: Boolean,
    val cloudDisplayName: String?
)

/**
 * Per-destination result of an export.
 * `null` means the destination was not attempted.
 */
data class ExportResult(
    val localSuccess: Boolean? = null,
    val cloudSuccess: Boolean? = null
)

/**
 * Result of preparing an export: file is ready, and optionally a cached password is available.
 */
data class ExportPreparation(
    val fileName: String,
    val cachedPassword: String?,
    val destination: ExportDestination = ExportDestination.LOCAL,
    val cloudDisplayName: String? = null
)

interface ImportExportPrefs {

    fun exportCustomWatchface(customWatchface: CwfData, withDate: Boolean = true)

    /**
     * The settings export that runs with no user present, from an automation rule.
     *
     * It writes to the same places as the manual export and waits for each of them, the cloud upload
     * too. Each place has its own result, and `null` means the user did not choose it. When both are
     * `null`, nothing was exported: for example, the cloud was chosen but is not signed in.
     */
    suspend fun exportSharedPreferencesNonInteractive(password: String): ExportResult
    fun exportUserEntriesCsv()
    suspend fun executeCsvExport(): ExportResult

    /**
     * Write one APS run to a debug file (engineering mode only).
     *
     * [input] and [output] are whole JSON documents, already serialised. Nothing here reads them -
     * they are wrapped in a small envelope and written out - so text is all this needs.
     */
    fun exportApsResult(algorithm: String?, input: String, output: String?)

    // Compose export support — discrete steps, no UI

    /** Check if master password has been configured */
    fun isMasterPasswordSet(): Boolean

    /** Verify a candidate password against the configured master password (settings are encrypted with it). */
    fun isMasterPasswordCorrect(password: String): Boolean

    /** Prepare export file and check for cached password. Returns null if file creation fails. */
    fun prepareExport(): ExportPreparation?

    /** Execute the actual export with the given password. Returns per-destination results. */
    suspend fun executeExport(password: String): ExportResult

    /** Cache the password for future exports. Returns the (possibly transformed) password to use. */
    fun cacheExportPassword(password: String): String

    /** Get a snapshot of the current export configuration. */
    fun getExportConfig(): ExportConfig

    /** Toggle export destination preferences (for inline FilterChips). */
    fun setSettingsLocalEnabled(enabled: Boolean)
    fun setSettingsCloudEnabled(enabled: Boolean)
    fun setLogEmailEnabled(enabled: Boolean)
    fun setLogCloudEnabled(enabled: Boolean)
    fun setCsvLocalEnabled(enabled: Boolean)
    fun setCsvCloudEnabled(enabled: Boolean)

    // Compose import support — discrete steps, no UI

    /** Get list of local preference files. */
    suspend fun getLocalImportFiles(): List<PrefsFile>

    /** Get a page of cloud preference files. Returns (files, nextPageToken). */
    suspend fun getCloudImportFiles(pageToken: String?): Pair<List<PrefsFile>, String?>

    /** Get total count of settings files in cloud. */
    suspend fun getCloudImportFileCount(): Int

    /** Attempt to decrypt a preference file with the given password. */
    fun decryptImportFile(file: PrefsFile, password: String): ImportDecryptResult

    /**
     * Applies the decrypted prefs to the live store and calls the plugin hooks.
     *
     * The store is NOT cleared. Each name is resolved to the key that owns it, the value is read as
     * that key's type, and only what would actually change is written - in one batch, then published
     * once. A name this build does not know is left alone rather than dropped.
     *
     * @param keepPumpSettings the user's choice on the import screen. When true, keys owned by a pump
     *        driver and the pump's own `ConfigBuilder_Enabled_*` entry are skipped, so the pump this
     *        phone is paired with keeps working. When false the file replaces them, which is what a
     *        restore onto a new phone with the same pump wants.
     * @return what changed, for the log and for what the user is told afterwards
     */
    suspend fun executeImport(prefs: Prefs, keepPumpSettings: Boolean): ImportOutcome

    /** What [executeImport] did, or what [previewImport] says it would do. */
    data class ImportOutcome(
        val changed: Int = 0,
        val unchanged: Int = 0,
        val pumpSkipped: Int = 0,
        val pumpWouldChange: Int = 0,
        val syncedSkipped: Int = 0,
        val notExportable: Int = 0,
        val unresolved: List<String> = emptyList(),
        val unreadable: List<String> = emptyList(),
        /**
         * Labels of the insulins rebuilt from a v3 (3.x) backup and added to the insulin list. Empty for
         * a v4 file, which carries the list itself. The user has to be told: the new insulin is not the
         * running one until a profile switch selects it.
         */
        val importedInsulins: List<String> = emptyList()
    )

    /**
     * What [executeImport] would do, without doing it.
     *
     * The import screen uses this to say how much actually changes, and how many pump settings the
     * checkbox is protecting - counted with the same filter that will run, so the number cannot
     * disagree with the outcome.
     */
    fun previewImport(prefs: Prefs, keepPumpSettings: Boolean): ImportOutcome

    /**
     * Tidy up after [executeImport], before the imported settings are applied.
     *
     * Was `prepareImportRestart`, from when an import ended by killing the process. It does not
     * prepare a restart and there is no longer one to prepare - the work itself (dropping pump log
     * state that belongs to the old settings, marking the setup wizard done) is still needed.
     */
    fun prepareImportedSettings()
}

/** Result of attempting to decrypt a preference file for import. */
sealed interface ImportDecryptResult {

    data class Success(
        val prefs: Prefs,
        val importOk: Boolean,
        val importPossible: Boolean
    ) : ImportDecryptResult

    data object WrongPassword : ImportDecryptResult
    data class Error(val message: String) : ImportDecryptResult
}