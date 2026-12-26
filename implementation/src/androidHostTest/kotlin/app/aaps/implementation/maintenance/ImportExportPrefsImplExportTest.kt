package app.aaps.implementation.maintenance

import androidx.documentfile.provider.DocumentFile
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.maintenance.CloudStorageProvider
import app.aaps.core.interfaces.maintenance.ExportResult
import app.aaps.core.interfaces.maintenance.FileListProvider
import app.aaps.core.interfaces.maintenance.Prefs
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.storage.Storage
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.userEntry.UserEntryPresentationHelper
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.objects.crypto.CryptoUtil
import app.aaps.core.ui.R
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.implementation.maintenance.cloud.CloudConstants
import app.aaps.implementation.maintenance.cloud.CloudStorageManager
import app.aaps.implementation.maintenance.formats.EncryptedPrefsFormat
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The manual settings export to a local file: the file is created only when the user confirms.
 *
 * `prepareExport` runs before the confirmation and password dialogs. It used to create the file, so a
 * cancelled export left an empty file with a normal backup name in the preferences folder (#5802).
 *
 * Also the unattended export, which must wait for the cloud upload before it reports (#5796).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImportExportPrefsImplExportTest : TestBaseWithProfile() {

    @Mock lateinit var sp: KeyValueStore
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var exportPasswordDataStore: ExportPasswordDataStore
    @Mock lateinit var encryptedPrefsFormat: EncryptedPrefsFormat
    @Mock lateinit var prefFileList: FileListProvider
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var dataInbox: DataInbox
    @Mock lateinit var cloudStorageManager: CloudStorageManager
    @Mock lateinit var userEntryPresentationHelper: UserEntryPresentationHelper
    @Mock lateinit var storage: Storage
    @Mock lateinit var cryptoUtil: CryptoUtil
    @Mock lateinit var applier: PreferenceImportApplier

    private lateinit var sut: ImportExportPrefsImpl

    @BeforeEach
    fun setUp() {
        sut = ImportExportPrefsImpl(
            aapsLogger, rh, sp, preferences, config, persistenceLayer, rxBus, exportPasswordDataStore, encryptedPrefsFormat,
            prefFileList, dateUtil, uiInteraction, context, dataInbox, activePlugin, cloudStorageManager,
            userEntryPresentationHelper, storage, cryptoUtil, applier
        )
        whenever(rh.gs(any<Int>())).thenReturn("msg")
        // Local only, and no stored password, so the dialogs would show.
        whenever(preferences.get(BooleanNonKey.ExportSettingsLocalEnabled)).thenReturn(true)
        whenever(preferences.get(BooleanNonKey.ExportSettingsCloudEnabled)).thenReturn(false)
        whenever(exportPasswordDataStore.getPasswordFromDataStore()).thenReturn(Triple("", false, false))
        whenever(prefFileList.ensurePreferenceDirExists()).thenReturn(mock<DocumentFile>())
        whenever(prefFileList.newPreferenceFileName()).thenReturn(FIRST_NAME, SECOND_NAME)
        whenever(prefFileList.newPreferenceFile(any())).thenReturn(mock<DocumentFile>())
    }

    @Test
    fun preparingTheExport_createsNoFile() {
        val preparation = sut.prepareExport()

        assertThat(preparation?.fileName).isEqualTo(FIRST_NAME)
        verify(prefFileList, never()).newPreferenceFile(any())
    }

    @Test
    fun confirmingTheExport_createsTheFileTheDialogNamed() = runTest {
        sut.prepareExport()

        sut.executeExport(PASSWORD)

        verify(prefFileList).newPreferenceFile(FIRST_NAME)
    }

    @Test
    fun aCancelledExportThenANewOne_createsOnlyTheNewFile() = runTest {
        // The user cancels the first dialog: nothing calls executeExport for it.
        sut.prepareExport()
        sut.prepareExport()

        sut.executeExport(PASSWORD)

        verify(prefFileList, never()).newPreferenceFile(FIRST_NAME)
        verify(prefFileList).newPreferenceFile(SECOND_NAME)
    }

    @Test
    fun aFolderThatCannotBeOpened_stopsTheExportBeforeTheDialogs() {
        whenever(prefFileList.ensurePreferenceDirExists()).thenReturn(null)

        assertThat(sut.prepareExport()).isNull()
    }

    @Test
    fun aFileThatCannotBeCreated_isAFailedLocalExport() = runTest {
        whenever(prefFileList.newPreferenceFile(any())).thenReturn(null)
        sut.prepareExport()

        val result = sut.executeExport(PASSWORD)

        assertThat(result.localSuccess).isFalse()
    }

    // ----- The name in the export -----

    @Test
    fun theExportCarriesTheInstanceName() = runTest {
        assertThat(exportedDeviceName(instanceName = "Alice")).isEqualTo("Alice")
    }

    /** With no name from the user the phone's own name is used. Here the phone gives none, so the default remains. */
    @Test
    fun theExportWithNoInstanceName_usesTheNameOfThePhone() = runTest {
        assertThat(exportedDeviceName(instanceName = "")).isEqualTo(DEFAULT_INSTANCE_NAME)
    }

    private suspend fun exportedDeviceName(instanceName: String): String? {
        whenever(preferences.get(StringKey.GeneralInstanceName)).thenReturn(instanceName)
        whenever(rh.gs(R.string.patient_name_default)).thenReturn(DEFAULT_INSTANCE_NAME)
        whenever(config.VERSION_NAME).thenReturn("4.1.0")
        whenever(config.FLAVOR).thenReturn("full")
        whenever(config.currentDeviceModelString).thenReturn("model")

        sut.prepareExport()
        sut.executeExport(PASSWORD)

        val prefs = argumentCaptor<Prefs>()
        verify(encryptedPrefsFormat).savePreferences(any(), prefs.capture(), any())
        return prefs.firstValue.metadata[PrefsMetadataKeyImpl.DEVICE_NAME]?.value
    }

    // ----- The unattended export (#5796) -----

    /** It used to start the upload in the background and report success before the upload ran. */
    @Test
    fun unattendedCloudExport_waitsForTheUpload_andReportsItsFailure() = runTest {
        val provider = cloudOnly()
        whenever(provider.testConnection()).thenReturn(false)

        val result = sut.exportSharedPreferencesNonInteractive(PASSWORD)

        assertThat(result).isEqualTo(ExportResult(localSuccess = null, cloudSuccess = false))
    }

    @Test
    fun unattendedCloudExport_thatDoesNotAnswer_isAFailedUploadAtTheLimit() = runTest {
        val provider = cloudOnly()
        whenever(provider.testConnection()).doSuspendableAnswer { awaitCancellation() }

        val result = sut.exportSharedPreferencesNonInteractive(PASSWORD)

        assertThat(result).isEqualTo(ExportResult(localSuccess = null, cloudSuccess = false))
        assertThat(testScheduler.currentTime).isEqualTo(CloudConstants.UNATTENDED_UPLOAD_LIMIT.inWholeMilliseconds)
    }

    /** The cloud is chosen but not signed in, and the local export is off: nothing ran. */
    @Test
    fun unattendedExport_withNoPlaceThatCanRun_reportsNoResult() = runTest {
        cloudOnly()
        whenever(cloudStorageManager.isCloudStorageActive()).thenReturn(false)

        val result = sut.exportSharedPreferencesNonInteractive(PASSWORD)

        assertThat(result).isEqualTo(ExportResult(localSuccess = null, cloudSuccess = null))
    }

    private fun cloudOnly(): CloudStorageProvider {
        val provider = mock<CloudStorageProvider>()
        whenever(preferences.get(BooleanNonKey.ExportSettingsLocalEnabled)).thenReturn(false)
        whenever(preferences.get(BooleanNonKey.ExportSettingsCloudEnabled)).thenReturn(true)
        whenever(cloudStorageManager.isCloudStorageActive()).thenReturn(true)
        whenever(cloudStorageManager.getActiveProvider()).thenReturn(provider)
        return provider
    }

    private companion object {

        const val FIRST_NAME = "2026-12-20_103351_full.json"
        const val SECOND_NAME = "2026-12-20_103412_full.json"
        const val PASSWORD = "password"
        const val DEFAULT_INSTANCE_NAME = "User"
    }
}
