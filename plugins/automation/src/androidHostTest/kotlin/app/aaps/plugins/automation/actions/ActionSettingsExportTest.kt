package app.aaps.plugins.automation.actions

import app.aaps.core.interfaces.maintenance.ExportResult
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Covers [ActionSettingsExport]: labels, icon/element type, validity, dialog flag, the text toJSON /
 * fromJSON round-trip, and what `doAction` reports for each outcome of the export.
 */
class ActionSettingsExportTest : ActionsTestBase() {

    private lateinit var sut: ActionSettingsExport

    @BeforeEach
    fun setup() {
        sut = ActionSettingsExport(aapsLogger, text, { pumpEnactResultProvider() }, rxBus, notificationManager, dateUtil, config, persistenceLayer, importExportPrefs, exportPasswordDataStore, preferences)
        whenever(exportPasswordDataStore.exportPasswordStoreEnabled()).thenReturn(true)
        whenever(exportPasswordDataStore.getPasswordFromDataStore()).thenReturn(Triple(PASSWORD, false, false))
    }

    @Test fun friendlyName() {
        assertThat(sut.friendlyName()).isEqualTo(CoreUiStrings.exportsettings)
    }

    @Test fun shortDescription() {
        assertThat(sut.shortDescription()).isEqualTo("Settings Export: ")
    }

    @Test fun iconElementValidityDialog() = runTest {
        assertThat(sut.composeIcon()).isNotNull()
        assertThat(sut.elementType()).isEqualTo(ElementType.SETTINGS)
        assertThat(sut.isValid()).isTrue()
        assertThat(sut.hasDialog()).isTrue()
    }

    @Test fun toJSON_defaultEmptyText() {
        val data = JSONObject(sut.toJSON()).getJSONObject("data")
        assertThat(data.getString("text")).isEqualTo("")
    }

    @Test fun jsonRoundTrip() {
        sut.fromJSON("""{"text":"hello"}""")
        val json = JSONObject(sut.toJSON())
        assertThat(json.getString("type")).isEqualTo("ActionSettingsExport")
        assertThat(json.getJSONObject("data").getString("text")).isEqualTo("hello")
    }

    // ----- doAction: what the user is told, and what the automation log shows (#5796) -----

    @Test fun anExportThatReachedEveryChosenPlace_isASuccess() = runTest {
        whenever(importExportPrefs.exportSharedPreferencesNonInteractive(PASSWORD)).thenReturn(ExportResult(localSuccess = true, cloudSuccess = true))

        val result = sut.doAction()

        assertThat(result.success).isTrue()
        assertThat(notified(NotificationLevel.INFO)).isEqualTo("Settings exported")
    }

    @Test fun aFailedCloudUpload_isAFailure_andSaysTheLocalFileIsThere() = runTest {
        whenever(importExportPrefs.exportSharedPreferencesNonInteractive(PASSWORD)).thenReturn(ExportResult(localSuccess = true, cloudSuccess = false))

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        assertThat(notified(NotificationLevel.IMPORTANT)).isEqualTo("Settings exported locally, but the export to cloud storage FAILED!")
    }

    @Test fun aFailedLocalFile_isAFailure_andSaysTheCloudCopyIsThere() = runTest {
        whenever(importExportPrefs.exportSharedPreferencesNonInteractive(PASSWORD)).thenReturn(ExportResult(localSuccess = false, cloudSuccess = true))

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        assertThat(notified(NotificationLevel.IMPORTANT)).isEqualTo("Settings exported to cloud storage, but the local export FAILED!")
    }

    @Test fun aFailedCloudUpload_withNoLocalExport_isAFailure() = runTest {
        whenever(importExportPrefs.exportSharedPreferencesNonInteractive(PASSWORD)).thenReturn(ExportResult(localSuccess = null, cloudSuccess = false))

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        assertThat(notified(NotificationLevel.IMPORTANT)).isEqualTo("Settings export FAILED!")
    }

    /** Cloud only, and the cloud is not signed in: no place could run, so there is no backup. */
    @Test fun noPlaceThatCouldRun_isAFailure() = runTest {
        whenever(importExportPrefs.exportSharedPreferencesNonInteractive(PASSWORD)).thenReturn(ExportResult(localSuccess = null, cloudSuccess = null))

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        assertThat(notified(NotificationLevel.IMPORTANT)).isEqualTo("Settings export FAILED!")
    }

    @Test fun anExpiredPassword_exportsNothing_andIsAFailure() = runTest {
        whenever(exportPasswordDataStore.getPasswordFromDataStore()).thenReturn(Triple(PASSWORD, true, false))

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        verify(importExportPrefs, never()).exportSharedPreferencesNonInteractive(any())
    }

    @Test fun aDisabledExport_exportsNothing_andIsAFailure() = runTest {
        whenever(exportPasswordDataStore.exportPasswordStoreEnabled()).thenReturn(false)

        val result = sut.doAction()

        assertThat(result.success).isFalse()
        verify(importExportPrefs, never()).exportSharedPreferencesNonInteractive(any())
    }

    /** The text of the one result notification, which must have [level]. */
    private fun notified(level: NotificationLevel): String {
        val text = argumentCaptor<String>()
        verify(notificationManager).post(eq(NotificationId.SETTINGS_EXPORT_RESULT), text.capture(), eq(level), any<Int>(), anyOrNull(), any(), anyOrNull())
        return text.firstValue
    }

    private companion object {

        const val PASSWORD = "password"
    }
}
