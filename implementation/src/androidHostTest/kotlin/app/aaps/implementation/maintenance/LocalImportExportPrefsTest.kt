package app.aaps.implementation.maintenance

import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.userEntry.UserEntryPresentationHelper
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.objects.crypto.platformCryptoPrimitives
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.maintenance.cloud.CloudStorageManager
import app.aaps.implementation.maintenance.formats.PrefsFormatCodec
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever

/**
 * The name in an export of iOS and desktop.
 *
 * iOS gives an app only "iPhone" as the name of the phone, so with that name every backup looks the same. The export
 * must carry the instance name from the settings, as Android does.
 */
class LocalImportExportPrefsTest : TestBaseWithProfile() {

    @Mock lateinit var store: KeyValueStore
    @Mock lateinit var passwordHasher: PasswordHasher
    @Mock lateinit var lister: PrefsFileLister
    @Mock lateinit var cloudStorageManager: CloudStorageManager
    @Mock lateinit var exportPasswordDataStore: ExportPasswordDataStore
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var userEntryPresentationHelper: UserEntryPresentationHelper
    @Mock lateinit var applier: PreferenceImportApplier
    @Mock lateinit var secureEncrypt: SecureEncrypt
    @Mock lateinit var textResolver: TextResolver

    private val files = object : PrefsFileAccess {
        val written = mutableMapOf<String, String>()
        override fun newExportName(flavour: String): String = FILE_NAME
        override fun newCsvName(): String = "entries.csv"
        override fun write(name: String, contents: String) {
            written[name] = contents
        }

        override fun list(): List<Pair<String, String>> = written.toList()
    }

    private lateinit var sut: LocalImportExportPrefs

    @BeforeEach
    fun setUp() {
        whenever(textResolver.gs(any())).thenReturn("text")
        whenever(textResolver.gs(CoreUiStrings.patient_name_default)).thenReturn(DEFAULT_INSTANCE_NAME)
        whenever(config.VERSION_NAME).thenReturn("4.1.0")
        whenever(config.FLAVOR).thenReturn("full")
        whenever(config.currentDeviceModelString).thenReturn("model")
        whenever(preferences.get(BooleanNonKey.ExportSettingsLocalEnabled)).thenReturn(true)
        sut = LocalImportExportPrefs(
            aapsLogger, preferences, store, config, dateUtil, activePlugin, passwordHasher, files, lister,
            cloudStorageManager, exportPasswordDataStore, persistenceLayer, userEntryPresentationHelper,
            CoroutineScope(Dispatchers.Unconfined), applier, secureEncrypt, textResolver
        )
    }

    @Test
    fun theExportCarriesTheInstanceName() = runTest {
        assertThat(exportedDeviceName(instanceName = "Alice")).isEqualTo("Alice")
    }

    @Test
    fun theExportWithNoInstanceName_carriesTheNameOfTheDevice() = runTest {
        assertThat(exportedDeviceName(instanceName = "")).isEqualTo(platformDeviceName())
    }

    @Test
    fun theExportWithTheDefaultInstanceName_carriesTheNameOfTheDevice() = runTest {
        assertThat(exportedDeviceName(instanceName = DEFAULT_INSTANCE_NAME)).isEqualTo(platformDeviceName())
    }

    private suspend fun exportedDeviceName(instanceName: String): String? {
        whenever(preferences.get(StringKey.GeneralInstanceName)).thenReturn(instanceName)

        assertThat(sut.executeExport("password").localSuccess).isTrue()

        val codec = PrefsFormatCodec(platformCryptoPrimitives(), textResolver, secureEncrypt)
        return codec.decodeMetadata(files.written.getValue(FILE_NAME))[PrefsMetadataKeyImpl.DEVICE_NAME]?.value
    }

    private companion object {

        const val FILE_NAME = "2026-12-26_103000_full.json"
        const val DEFAULT_INSTANCE_NAME = "User"
    }
}
