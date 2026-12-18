package app.aaps.pump.omnipod.omnipod5.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStringIds
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.omnipod5.Omnipod5StringIds
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Base64

/**
 * The two settings screens for the Omnipod 5 certificates that have no web page in them, each with its real view
 * model: [O5CredentialListScreen], the list of the installed certificates, and [O5CredentialManualImportScreen],
 * where the user pastes one.
 *
 * A pod is paired with one of these certificates and talks only to a phone that has it. So the list must show which
 * certificates are installed, and it must not let the user remove one while a pod is active: that pod could not be
 * reached again. The import must say what went wrong and keep the pasted text, so the user can correct it.
 *
 * The view model reads the process-wide [O5RegistrationData], so each test empties it before and after.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class O5CredentialScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val storage = mock<SecureO5RegistrationStorage>()
    private val podStateManager = InMemoryO5PodStateManager()
    private val preferences = mock<Preferences>()

    /** Gives the real texts of the app, so a test reads what the user reads. */
    private val rh = mock<TextResolver>()

    /** The pod state in the preferences. A new value makes the view model look at the pod again. */
    private val podStateUpdates = MutableStateFlow("")

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val listTitle: String get() = text(Omnipod5Strings.omnipod_5_certificate_store_installed_certificates)
    private val controllerRow: String get() = text(Omnipod5Strings.omnipod_5_certificate_store_controller_id, CONTROLLER_ID_TEXT)
    private val imported: String get() = text(Omnipod5Strings.omnipod_5_certificate_store_imported, CONTROLLER_ID_TEXT)
    private val removeBlocked: String get() = text(Omnipod5Strings.omnipod_5_certificate_store_remove_blocked)
    private val remove: String get() = text(CoreUiStrings.remove)
    private val importButton: String get() = text(CoreUiStrings.import_btn)
    private val pasteFirst: String get() = text(Omnipod5Strings.omnipod_5_certificate_import_paste_first)
    private val parseError: String get() = text(Omnipod5Strings.omnipod_5_certificate_import_parse_error)

    /** The app's text of [ref], the way the phone shows it. */
    private fun text(ref: TextRef, vararg args: Any?): String =
        context.getString(checkNotNull(TextRefIdRegistry.idOf(ref as TextRef.Named)) { "no id for $ref" }, *args)

    @Before
    fun setUp() {
        clearCertificates()
        whenever(preferences.observe(O5StringNonPreferenceKey.PodState)).thenReturn(podStateUpdates)
        whenever(storage.persistEntry(any(), any())).thenReturn(true)
        TextRefIdRegistry.register("omnipod5") { name -> Omnipod5StringIds.idOf(name) }
        TextRefIdRegistry.register("coreUi") { name -> CoreUiStringIds.idOf(name) }
        doAnswer { text(it.getArgument(0)) }.whenever(rh).gs(any<TextRef>())
        doAnswer { text(it.getArgument(0), *it.arguments.drop(1).toTypedArray()) }.whenever(rh).gs(any<TextRef>(), anyVararg())
    }

    @After
    fun tearDown() = clearCertificates()

    private fun clearCertificates() = O5RegistrationData.allValues.forEach { O5RegistrationData.remove(it.controllerId) }

    /** A certificate as the user pastes it: the controller id, the two keys in base64, and no certificates. */
    private fun packedCertificate(): String {
        val privateKey = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val publicKey = Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7, 8))
        return "$CONTROLLER_ID|$privateKey|$publicKey||"
    }

    private fun installCertificate() {
        assertThat(O5RegistrationData.installPacked(packedCertificate())).isTrue()
    }

    private fun newViewModel() = O5CredentialImportViewModel(storage, podStateManager, preferences, rh)

    private fun showList(): O5CredentialImportViewModel = newViewModel().also { viewModel ->
        compose.setContent {
            MaterialTheme { O5CredentialListScreen(viewModel = viewModel, rh = rh) }
        }
    }

    private fun showManualImport(): O5CredentialImportViewModel = newViewModel().also { viewModel ->
        compose.setContent {
            MaterialTheme { O5CredentialManualImportScreen(viewModel = viewModel, rh = rh) }
        }
    }

    private fun paste(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)

    // ---- The list ---------------------------------------------------------------------------------------------------

    @Test
    fun withNoCertificateTheListScreenShowsNoList() {
        showList()

        compose.onNodeWithText(listTitle).assertDoesNotExist()
        compose.onNodeWithText(remove).assertDoesNotExist()
        compose.onNodeWithText(removeBlocked).assertDoesNotExist()
    }

    @Test
    fun anInstalledCertificateIsListedWithItsControllerAndWhereItCameFrom() {
        installCertificate()

        showList()

        compose.onNodeWithText(listTitle).assertIsDisplayed()
        compose.onNodeWithText(controllerRow).assertIsDisplayed()
        compose.onNodeWithText("Imported").assertIsDisplayed()
        compose.onNodeWithText(remove).assertIsEnabled()
        compose.onNodeWithText(removeBlocked).assertDoesNotExist()
    }

    @Test
    fun removeTakesTheCertificateOutOfTheListAndOutOfTheStorage() {
        installCertificate()
        showList()

        compose.onNodeWithText(remove).performClick()

        compose.onNodeWithText(controllerRow).assertDoesNotExist()
        compose.onNodeWithText(listTitle).assertDoesNotExist()
        assertThat(O5RegistrationData.contains(CONTROLLER_ID)).isFalse()
        verify(storage).removeEntry(CONTROLLER_ID)
    }

    @Test
    fun withAnActivePodRemoveIsOffAndTheScreenSaysWhy() {
        installCertificate()
        podStateManager.activationProgress = ActivationProgress.COMPLETED

        showList()

        compose.onNodeWithText(controllerRow).assertIsDisplayed()
        compose.onNodeWithText(remove).assertIsNotEnabled()
        compose.onNodeWithText(removeBlocked).assertIsDisplayed()
        verify(storage, never()).removeEntry(CONTROLLER_ID)
    }

    @Test
    fun whenThePodIsGoneRemoveIsOnAgain() {
        installCertificate()
        podStateManager.activationProgress = ActivationProgress.COMPLETED
        showList()
        compose.onNodeWithText(remove).assertIsNotEnabled()

        compose.runOnIdle {
            podStateManager.reset()
            podStateUpdates.value = "no pod"
        }

        compose.onNodeWithText(remove).assertIsEnabled()
        compose.onNodeWithText(removeBlocked).assertDoesNotExist()
    }

    @Test
    fun aCertificateFromThePairingPageShowsAsImportedAndIsListed() {
        val viewModel = showList()

        compose.runOnIdle { assertThat(viewModel.importFromWebMessage(packedCertificate())).isTrue() }

        compose.onNodeWithText(imported).assertIsDisplayed()
        compose.onNodeWithText(controllerRow).assertIsDisplayed()
    }

    @Test
    fun aCertificateFromThePairingPageThatCannotBeReadShowsTheReasonAndNoList() {
        val viewModel = showList()

        compose.runOnIdle { assertThat(viewModel.importFromWebMessage("not a certificate")).isFalse() }

        compose.onNodeWithText(parseError).assertIsDisplayed()
        compose.onNodeWithText(listTitle).assertDoesNotExist()
    }

    // ---- The manual import --------------------------------------------------------------------------------------------

    @Test
    fun theImportScreenSaysWhatToPasteAndOffersImport() {
        showManualImport()

        compose.onNodeWithText(text(Omnipod5Strings.omnipod_5_certificate_manual_import_title)).assertIsDisplayed()
        compose.onNodeWithText(text(Omnipod5Strings.omnipod_5_certificate_manual_import_description)).assertIsDisplayed()
        compose.onNodeWithText(text(Omnipod5Strings.omnipod_5_certificate_manual_import_label)).assertIsDisplayed()
        compose.onNodeWithText(importButton).assertIsEnabled()
    }

    @Test
    fun importWithNothingPastedAsksForACertificate() {
        showManualImport()

        compose.onNodeWithText(importButton).performClick()

        compose.onNodeWithText(pasteFirst).assertIsDisplayed()
        verify(storage, never()).persistEntry(any(), any())
    }

    @Test
    fun aPastedCertificateIsInstalledStoredAndTheFieldIsEmptyAgain() {
        val viewModel = showManualImport()
        paste(packedCertificate())

        compose.onNodeWithText(importButton).performClick()

        compose.onNodeWithText(imported).assertIsDisplayed()
        compose.onNodeWithText(packedCertificate()).assertDoesNotExist()
        assertThat(viewModel.inputText.value).isEmpty()
        verify(storage).persistEntry(O5RegistrationData.get(CONTROLLER_ID)!!, O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun aPastedTextThatIsNoCertificateShowsTheReasonAndStaysInTheField() {
        showManualImport()
        paste("not a certificate")

        compose.onNodeWithText(importButton).performClick()

        compose.onNodeWithText(parseError).assertIsDisplayed()
        compose.onNodeWithText("not a certificate").assertIsDisplayed()
        verify(storage, never()).persistEntry(any(), any())
    }

    @Test
    fun aChangeOfTheTextTakesTheOldReasonAway() {
        showManualImport()
        paste("not a certificate")
        compose.onNodeWithText(importButton).performClick()
        compose.onNodeWithText(parseError).assertIsDisplayed()

        paste(" at all")

        compose.onNodeWithText(parseError).assertDoesNotExist()
    }

    private companion object {

        const val CONTROLLER_ID = 0x1234ABCDL
        const val CONTROLLER_ID_TEXT = "0x1234ABCD"
    }
}
