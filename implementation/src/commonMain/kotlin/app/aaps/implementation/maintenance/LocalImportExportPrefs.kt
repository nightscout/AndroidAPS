package app.aaps.implementation.maintenance

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.maintenance.ExportConfig
import app.aaps.core.interfaces.maintenance.ExportPreparation
import app.aaps.core.interfaces.maintenance.ExportResult
import app.aaps.core.interfaces.maintenance.ImportDecryptResult
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.maintenance.PrefMetadata
import app.aaps.core.interfaces.maintenance.PrefMetadataMap
import app.aaps.core.interfaces.maintenance.Prefs
import app.aaps.core.interfaces.maintenance.PrefsFile
import app.aaps.core.interfaces.maintenance.PrefsMetadataKey
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.weardata.CwfData
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.userEntry.UserEntryPresentationHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.crypto.platformCryptoPrimitives
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.maintenance.cloud.CloudConstants
import app.aaps.implementation.maintenance.cloud.CloudStorageManager
import app.aaps.implementation.maintenance.formats.ExportMetadata
import app.aaps.implementation.maintenance.formats.PrefsFormatCodec
import app.aaps.implementation.maintenance.formats.PrefsTransfer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Exporting and importing AAPS settings, for every platform that keeps its exports in a folder.
 *
 * This was `IosImportExportPrefs`, and moving it here is the point: exactly one line of it was ever
 * about iOS - the device name - while the rest is the format, the crypto and the orchestration, all
 * of which are the same everywhere. Desktop refused this feature for a long time on the grounds that
 * a second implementation of an encrypted stored format is how two platforms silently stop matching.
 * That was right, and the answer is not to write a second one but to have no second one: there is a
 * single [PrefsFormatCodec], and the only thing a platform supplies is [PrefsFileAccess].
 *
 * Android keeps its own `ImportExportPrefsImpl`, which is a different job - the Storage Access
 * Framework, WorkManager, cloud providers and CSV export - and not something to force into this.
 *
 * ## What this deliberately does not do
 *
 * No cloud, no CSV export, no watchface export, no APS result dump. Each says so in the log rather
 * than returning a shape that looks like success, and `getExportConfig` reports the cloud as
 * inactive, which is true rather than a placeholder.
 */
@Suppress("TooManyFunctions")
class LocalImportExportPrefs(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    store: KeyValueStore,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val activePlugin: ActivePlugin,
    private val passwordHasher: PasswordHasher,
    private val files: PrefsFileAccess,
    private val lister: PrefsFileLister,
    private val cloudStorageManager: CloudStorageManager,
    private val exportPasswordDataStore: ExportPasswordDataStore,
    private val persistenceLayer: PersistenceLayer,
    private val userEntryPresentationHelper: UserEntryPresentationHelper,
    private val appScope: CoroutineScope,
    private val applier: PreferenceImportApplier,
    secureEncrypt: SecureEncrypt,
    private val textResolver: TextResolver
) : ImportExportPrefs {

    private val codec = PrefsFormatCodec(platformCryptoPrimitives(), textResolver, secureEncrypt)
    private val transfer = PrefsTransfer(codec, store) { preferences.isExportableKey(it) }

    // ----- The master password, which is what an export is encrypted with -----

    override fun isMasterPasswordSet(): Boolean =
        !preferences.getIfExists(StringKey.ProtectionMasterPassword).isNullOrEmpty()

    override fun isMasterPasswordCorrect(password: String): Boolean {
        val masterHash = preferences.getIfExists(StringKey.ProtectionMasterPassword)
        return !masterHash.isNullOrEmpty() && passwordHasher.checkPassword(password, masterHash)
    }

    /**
     * Keeps the export password so a scheduled export can run without asking for it.
     *
     * The same store Android uses. `ActionSettingsExport` is an automation action in `commonMain`, so
     * a rule that exports on a schedule can be built on any platform, and it needs the password to
     * still be there when it fires.
     */
    override fun cacheExportPassword(password: String): String =
        exportPasswordDataStore.putPasswordToDataStore(password)

    // ----- Where an export goes. There is no cloud here, and this says so rather than failing -----

    /**
     * What the export screen shows, cloud included.
     *
     * The cloud half used to be hardcoded to "no", which was true when this was written and iOS had
     * no provider. It stopped being true the moment one existed, and the symptom was a sign in that
     * genuinely worked while every Cloud button stayed grey - the screen was reading an answer that
     * could no longer change. Asked of [CloudStorageManager] now, the same way Android asks.
     */
    override fun getExportConfig(): ExportConfig {
        val isCloudActive = cloudStorageManager.isCloudStorageActive()
        val provider = cloudStorageManager.getActiveProvider()
        val hasCloudError = isCloudActive && (provider?.hasConnectionError() == true || provider?.hasValidCredentials() != true)
        return ExportConfig(
            isCloudActive = isCloudActive,
            isCloudError = hasCloudError,
            hasCloudCredentials = cloudStorageManager.hasAnyCloudCredentials(),
            settingsLocal = preferences.get(BooleanNonKey.ExportSettingsLocalEnabled),
            settingsCloud = preferences.get(BooleanNonKey.ExportSettingsCloudEnabled),
            logEmail = preferences.get(BooleanNonKey.ExportLogEmailEnabled),
            logCloud = preferences.get(BooleanNonKey.ExportLogCloudEnabled),
            csvLocal = preferences.get(BooleanNonKey.ExportCsvLocalEnabled),
            csvCloud = preferences.get(BooleanNonKey.ExportCsvCloudEnabled),
            cloudDisplayName = provider?.displayName
        )
    }

    override fun setSettingsLocalEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportSettingsLocalEnabled, enabled)
    override fun setCsvLocalEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportCsvLocalEnabled, enabled)
    override fun setLogEmailEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportLogEmailEnabled, enabled)

    /** No cloud here, so these stay off however they are set. */
    // Real, now that there is a cloud to enable. These were stubs written when there was not, and a
    // stub here is worse than it looks: the switch moves, nothing is stored, and the next export goes
    // locally while the screen says otherwise.
    override fun setSettingsCloudEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportSettingsCloudEnabled, enabled)
    override fun setLogCloudEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportLogCloudEnabled, enabled)
    override fun setCsvCloudEnabled(enabled: Boolean) = preferences.put(BooleanNonKey.ExportCsvCloudEnabled, enabled)

    // ----- Export -----

    /** The file name that [prepareExport] gave to the confirmation dialog, for [executeExport] to write. */
    private var pendingExportName: String? = null

    /**
     * The name is generated once and carried, not generated again at write time.
     *
     * Both used to call `newExportName`, seconds apart, so the confirmation dialog could name a file
     * that did not match the one on disk - the names carry a timestamp to the second.
     */
    override fun prepareExport(): ExportPreparation {
        val name = files.newExportName(config.FLAVOR)
        pendingExportName = name
        return ExportPreparation(fileName = name, cachedPassword = null)
    }

    override suspend fun executeExport(password: String): ExportResult {
        val name = pendingExportName ?: files.newExportName(config.FLAVOR)
        pendingExportName = null
        return exportTo(name, password, cloudLimit = Duration.INFINITE)
    }

    /**
     * The same places as [executeExport], with a new file name, because no dialog named one.
     *
     * This used to write a local file only, also when the user chose the cloud and turned the local
     * export off (#5796).
     */
    override suspend fun exportSharedPreferencesNonInteractive(password: String): ExportResult =
        exportTo(files.newExportName(config.FLAVOR), password, cloudLimit = CloudConstants.UNATTENDED_UPLOAD_LIMIT)

    /**
     * Writes the export to wherever the user chose, which may be both places.
     *
     * Each destination is reported on its own. A cloud upload that fails while the local file was
     * written is not a failed export, and saying so would send someone looking for a backup they
     * already have; the other way round matters just as much.
     *
     * An upload that takes longer than [cloudLimit] is a failed one.
     */
    private suspend fun exportTo(name: String, password: String, cloudLimit: Duration): ExportResult {
        val exportConfig = getExportConfig()
        val toLocal = exportConfig.settingsLocal
        val toCloud = exportConfig.settingsCloud && exportConfig.isCloudActive
        val contents = runCatching { transfer.exportContents(metadataForExport(), password) }
            .getOrElse {
                aapsLogger.error(LTag.CORE, "Settings could not be prepared for export: ${it.message}")
                return ExportResult(localSuccess = if (toLocal) false else null, cloudSuccess = if (toCloud) false else null)
            }

        val localSuccess = if (toLocal) writeContents(name, contents) else null
        val cloudSuccess = if (toCloud) withTimeoutOrNull(cloudLimit) { uploadToCloud(contents) } == true else null
        return ExportResult(localSuccess = localSuccess, cloudSuccess = cloudSuccess)
    }

    /**
     * Sends the export to the active cloud provider.
     *
     * The bytes are already in hand, so there is no temporary file: the Android version writes one
     * because its uploader takes a document, and nothing here needs that. The folder is the same
     * `CLOUD_PATH_SETTINGS` every platform uses, so one account's backups sit together whichever
     * device wrote them.
     */
    private suspend fun uploadToCloud(contents: String): Boolean {
        val provider = cloudStorageManager.getActiveProvider()
        if (provider == null) {
            aapsLogger.error(LTag.CORE, "Export to the cloud was asked for with no provider signed in")
            return false
        }
        val name = files.newExportName(config.FLAVOR)
        return runCatching {
            provider.uploadFileToPath(name, contents.encodeToByteArray(), "application/json", CloudConstants.CLOUD_PATH_SETTINGS) != null
        }.getOrElse {
            aapsLogger.error(LTag.CORE, "Export to the cloud failed: ${it.message}")
            false
        }.also { ok -> aapsLogger.info(LTag.CORE, if (ok) "Settings exported to the cloud as $name" else "Settings were not exported to the cloud") }
    }

    private fun writeContents(name: String, contents: String): Boolean =
        try {
            files.write(name, contents)
            aapsLogger.info(LTag.CORE, "Settings exported to $name")
            true
        } catch (e: Throwable) {
            aapsLogger.error(LTag.CORE, "Settings export to $name failed: ${e.message}")
            false
        }

    /** The platform finds the device name; [ExportMetadata] decides what an export is stamped with. */
    private fun metadataForExport(): Map<PrefsMetadataKey, PrefMetadata> = ExportMetadata.forExport(
        deviceName = ExportMetadata.deviceName(
            instanceName = preferences.get(StringKey.GeneralInstanceName),
            defaultInstanceName = textResolver.gs(CoreUiStrings.patient_name_default),
            systemName = platformDeviceName()
        ),
        createdAt = dateUtil.toISOString(dateUtil.now()),
        version = config.VERSION_NAME,
        flavour = config.FLAVOR,
        deviceModel = config.currentDeviceModelString
    )

    // ----- The user entry log, as a CSV -----

    /**
     * The last 90 days of user entries, written beside the settings exports.
     *
     * Android does the same thing through a WorkManager job so it survives the screen going away.
     * There is no WorkManager here and no need for one: neither an iOS app nor a desktop window is
     * killed mid-export the way a backgrounded Android activity can be, and the work is a database
     * read and one file write.
     *
     * It is not encrypted, and neither is Android's - it holds what the user already sees in the
     * treatment log, and its value is being readable in a spreadsheet.
     */
    override suspend fun executeCsvExport(): ExportResult {
        val since = MidnightTime.last(SystemTimeZone.current()) - T.days(CSV_DAYS).msecs()
        val entries = persistenceLayer.getUserEntryFilteredDataFromTime(since)
        val name = files.newCsvName()
        return try {
            files.write(name, userEntryPresentationHelper.userEntriesToCsv(entries))
            aapsLogger.info(LTag.CORE, "Exported ${entries.size} user entries to $name")
            ExportResult(localSuccess = true)
        } catch (e: Throwable) {
            aapsLogger.error(LTag.CORE, "User entry export to $name failed: ${e.message}")
            ExportResult(localSuccess = false)
        }
    }

    /**
     * The same export, from a screen that cannot wait for it.
     *
     * Android enqueues a worker here; this runs it on the application scope, which outlives the
     * screen that asked. Failures are reported the same way - in the log, by [executeCsvExport].
     */
    override fun exportUserEntriesCsv() {
        appScope.launch { executeCsvExport() }
    }

    // ----- Import -----

    override suspend fun getLocalImportFiles(): List<PrefsFile> = lister.list()

    override fun decryptImportFile(file: PrefsFile, password: String): ImportDecryptResult =
        transfer.importResult(file.content, password, config.isEngineeringMode())
            .also { if (it is ImportDecryptResult.Error) aapsLogger.error(LTag.CORE, "Reading ${file.name} failed: ${it.message}") }

    override suspend fun executeImport(prefs: Prefs, keepPumpSettings: Boolean): ImportExportPrefs.ImportOutcome {
        activePlugin.beforeImport()
        val outcome = applier.apply(prefs, keepPumpSettings)
        activePlugin.afterImport()
        aapsLogger.info(
            LTag.CORE,
            "Import applied: ${outcome.changed} changed, ${outcome.unchanged} already matched, " +
                "${outcome.pumpSkipped} pump settings kept (${outcome.pumpWouldChange} would have changed), " +
                "${outcome.syncedSkipped} synced keys left to the master, ${outcome.notExportable} refused as device state, " +
                "${outcome.unresolved.size} unknown names left alone, ${outcome.unreadable.size} unreadable values skipped"
        )
        if (outcome.unresolved.isNotEmpty()) aapsLogger.debug(LTag.CORE, "Import: names this build does not know: ${outcome.unresolved}")
        return outcome
    }

    override fun previewImport(prefs: Prefs, keepPumpSettings: Boolean): ImportExportPrefs.ImportOutcome =
        applier.preview(prefs, keepPumpSettings)

    override fun prepareImportedSettings() {
        preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
    }

    // ----- Not this feature. Each says so rather than looking like it worked -----

    /**
     * The exports in the cloud, with their contents, so the list can show what is in each.
     *
     * Each file is downloaded to read its metadata - the flavour and version the import screen gates
     * on. That is a download per row, which is why the page is small; a listing that only named the
     * files would show rows the import screen then refuses.
     */
    override suspend fun getCloudImportFiles(pageToken: String?): Pair<List<PrefsFile>, String?> {
        val provider = cloudStorageManager.getActiveProvider() ?: return emptyList<PrefsFile>() to null
        return runCatching {
            provider.getOrCreateFolderPath(CloudConstants.CLOUD_PATH_SETTINGS)?.let { provider.setSelectedFolderId(it) }
            val page = provider.listSettingsFiles(pageSize = CloudConstants.DEFAULT_PAGE_SIZE, pageToken = pageToken)
            val exports = page.files.filter { EXPORT_NAME.containsMatchIn(it.name) }.mapNotNull { file ->
                val bytes = provider.downloadFile(file.id) ?: return@mapNotNull null
                val contents = bytes.decodeToString()
                PrefsFile(name = file.name, content = contents, metadata = lister.metadataOf(contents), id = file.id)
            }
            exports to page.nextPageToken
        }.getOrElse {
            aapsLogger.error(LTag.CORE, "The cloud exports could not be listed: ${it.message}")
            emptyList<PrefsFile>() to null
        }
    }

    override suspend fun getCloudImportFileCount(): Int =
        runCatching { cloudStorageManager.getActiveProvider()?.countSettingsFiles() ?: 0 }.getOrDefault(0)
    override fun exportCustomWatchface(customWatchface: CwfData, withDate: Boolean) = notHere("exportCustomWatchface")
    override fun exportApsResult(algorithm: String?, input: String, output: String?) = notHere("exportApsResult")

    private fun notHere(what: String) = aapsLogger.debug(LTag.CORE, "Not implemented on this platform: ImportExportPrefs.$what")

    private companion object {

        /** `2026-09-05_210602_full.json`. Anything else in the folder is not one of ours. */
        private val EXPORT_NAME = Regex("^\\d{4}-\\d{2}-\\d{2}_\\d{6}.*\\.json$", RegexOption.IGNORE_CASE)

        /** The same window Android exports, so the two produce comparable files. */
        private const val CSV_DAYS = 90L
    }
}

/**
 * The exports sitting in the directory, with enough metadata for a list to show them.
 *
 * Shared because two callers need the same answer: the import screen, and the setup wizard's
 * decision about whether to offer importing at all. A second copy of this would be the kind that
 * quietly disagrees - the wizard offering a file the import screen then refuses, or the other way
 * round.
 */
@SingleIn(AppScope::class)
@Inject
class PrefsFileLister(
    private val files: PrefsFileAccess,
    secureEncrypt: SecureEncrypt,
    textResolver: TextResolver
) {

    private val codec = PrefsFormatCodec(platformCryptoPrimitives(), textResolver, secureEncrypt)

    /** Only files that really are exports. Anything else in the directory is somebody else's. */
    fun list(): List<PrefsFile> = files.list().mapNotNull { (name, contents) ->
        if (!codec.looksLikePreferences(contents)) null
        else PrefsFile(name = name, content = contents, metadata = metadataOf(contents))
    }

    /**
     * What a file says about itself, without the password.
     *
     * Shared with the cloud listing, which has the contents in hand from a download rather than from
     * a directory. Both lists gate on the same metadata, so both have to read it the same way.
     */
    fun metadataOf(contents: String): PrefMetadataMap = codec.decodeMetadata(contents)
}

/**
 * The file half of an export, kept apart from the format so both can be tested on their own.
 *
 * A fake of this in a test writes to a map instead of a real directory, which is what lets the export
 * and import path be tested without a simulator or a temp folder holding real files.
 */
interface PrefsFileAccess {

    /** The name a new export gets, in the same shape Android uses: `2026-09-05_143022_full.json`. */
    fun newExportName(flavour: String): String

    /** The name a user-entry CSV gets, again matching Android: `2026-09-05_143022_UserEntry.csv`. */
    fun newCsvName(): String
    fun write(name: String, contents: String)

    /** Only the exports. A CSV lives in the same folder and is not one, so it is not listed. */
    fun list(): List<Pair<String, String>>
}
