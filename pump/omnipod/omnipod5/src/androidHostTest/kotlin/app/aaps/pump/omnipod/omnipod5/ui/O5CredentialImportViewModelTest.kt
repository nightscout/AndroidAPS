package app.aaps.pump.omnipod.omnipod5.ui

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.formatControllerId
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.Base64

/**
 * [O5CredentialImportViewModel] - manipulates the process-wide [O5RegistrationData] registry,
 * so every test cleans it up in @BeforeEach/@AfterEach to avoid cross-test pollution (same
 * discipline as [app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5CertificateStoreTest] etc).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class O5CredentialImportViewModelTest {

    private val secureO5RegistrationStorage = mock<SecureO5RegistrationStorage>()
    private val podStateManager = InMemoryO5PodStateManager()
    private val preferences = mock<Preferences>()
    private val rh = mock<TextResolver>()
    private val podStateUpdates = MutableStateFlow("")

    private fun newViewModel() = O5CredentialImportViewModel(secureO5RegistrationStorage, podStateManager, preferences, rh)

    private fun packedCredential(controllerId: Long, privateKey: ByteArray = byteArrayOf(1, 2, 3, 4)): String {
        val privB64 = Base64.getEncoder().encodeToString(privateKey)
        val pubB64 = Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7, 8))
        return "$controllerId|$privB64|$pubB64||"
    }

    @BeforeEach
    fun clearRegistrationData() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        O5RegistrationData.allValues.forEach { O5RegistrationData.remove(it.controllerId) }
        podStateManager.reset()
        podStateUpdates.value = ""
        whenever(preferences.observe(O5StringNonPreferenceKey.PodState)).thenReturn(podStateUpdates)
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_paste_first)).thenReturn("Paste a certificate string first")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_empty)).thenReturn("Empty certificate received")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_parse_error)).thenReturn("Could not parse that certificate")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_store_remove_blocked)).thenReturn("Certificate can only be removed when there is no active pod")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_failed)).thenReturn("Could not import")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_pod_in_use)).thenReturn("Pod in use")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_not_saved)).thenReturn("Not saved")
        whenever(secureO5RegistrationStorage.persistEntry(any(), any())).thenReturn(true)
    }

    @AfterEach
    fun tearDown() {
        O5RegistrationData.allValues.forEach { O5RegistrationData.remove(it.controllerId) }
        podStateManager.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun `importCurrentInput fails with a helpful message when the input is blank`() {
        val vm = newViewModel()
        vm.onInputChanged("   ")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isInstanceOf(ImportResult.Failure::class.java)
    }

    @Test
    fun `importCurrentInput fails when the certificate string is malformed`() {
        val vm = newViewModel()
        vm.onInputChanged("not a valid certificate string")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isInstanceOf(ImportResult.Failure::class.java)
    }

    @Test
    fun `importCurrentInput fails when certificate JSON misses a required key`() {
        val vm = newViewModel()
        vm.onInputChanged("""{"controllerId":"1","privateKey":"a","publicKey":"b","intermediateCA":"c"}""")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not parse that certificate"))
    }

    @Test
    fun `importCurrentInput fails when certificate JSON has a null required key`() {
        val vm = newViewModel()
        vm.onInputChanged("""{"controllerId":"1","privateKey":null,"publicKey":"b","intermediateCA":"c","tlsCertificate":"d"}""")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not parse that certificate"))
    }

    @Test
    fun `importCurrentInput installs, persists, and reports success for a well-formed certificate`() {
        val vm = newViewModel()
        val controllerId = 99887766L
        vm.onInputChanged(packedCredential(controllerId))

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(controllerId))
        assertThat(vm.inputText.value).isEmpty()
        assertThat(O5RegistrationData.contains(controllerId)).isTrue()
        verify(secureO5RegistrationStorage).persistEntry(
            O5RegistrationData.get(controllerId)!!,
            O5RegistrationData.O5RegistrationSource.IMPORTED
        )
    }

    @Test
    fun `importCurrentInput updates installedCredentials after a successful import`() {
        val vm = newViewModel()
        val controllerId = 55443322L
        vm.onInputChanged(packedCredential(controllerId))

        vm.importCurrentInput()

        assertThat(vm.installedCredentials.value).hasSize(1)
        assertThat(vm.installedCredentials.value[0].controllerId).isEqualTo(controllerId)
        assertThat(vm.installedCredentials.value[0].source).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `onInputChanged updates inputText and clears a stale import result`() {
        val vm = newViewModel()
        vm.onInputChanged("not valid")
        vm.importCurrentInput()
        assertThat(vm.importResult.value).isNotEqualTo(ImportResult.None)

        vm.onInputChanged("something new")

        assertThat(vm.inputText.value).isEqualTo("something new")
        assertThat(vm.importResult.value).isEqualTo(ImportResult.None)
    }

    @Test
    fun `removeCredential removes from the registry and persisted storage, then refreshes the list`() {
        val vm = newViewModel()
        val controllerId = 11223344L
        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        assertThat(vm.installedCredentials.value).hasSize(1)

        vm.removeCredential(controllerId)

        assertThat(O5RegistrationData.contains(controllerId)).isFalse()
        assertThat(vm.installedCredentials.value).isEmpty()
        verify(secureO5RegistrationStorage).removeEntry(controllerId)
    }

    @Test
    fun `removeCredential does not remove when there is an active pod`() {
        val vm = newViewModel()
        val controllerId = 11223344L
        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        podStateManager.activationProgress = ActivationProgress.COMPLETED
        podStateUpdates.value = "active"

        vm.removeCredential(controllerId)

        assertThat(O5RegistrationData.contains(controllerId)).isTrue()
        assertThat(vm.installedCredentials.value).hasSize(1)
        assertThat(vm.importResult.value).isEqualTo(ImportResult.RemoveBlocked)
        verify(secureO5RegistrationStorage, never()).removeEntry(controllerId)
    }

    /** The certificate signs every session from the pairing on, also before the activation is done. */
    @Test
    fun `removeCredential does not remove while a pod is being activated`() {
        val vm = newViewModel()
        val controllerId = 11223344L
        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        podStateManager.ltk = ByteArray(16)
        podStateUpdates.value = "paired"
        assertThat(vm.canRemoveCertificate.value).isFalse()

        vm.removeCredential(controllerId)

        assertThat(O5RegistrationData.contains(controllerId)).isTrue()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.RemoveBlocked)
        verify(secureO5RegistrationStorage, never()).removeEntry(controllerId)
    }

    private fun aPodPairedWith(controllerId: Long) {
        podStateManager.controllerId = controllerId
        podStateManager.ltk = ByteArray(16)
        podStateManager.activationProgress = ActivationProgress.COMPLETED
    }

    @Test
    fun `an import does not replace the key the pod in use was paired with`() {
        val vm = newViewModel()
        val controllerId = 11223344L
        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        val inUse = O5RegistrationData.get(controllerId)!!
        aPodPairedWith(controllerId)

        vm.onInputChanged(packedCredential(controllerId, privateKey = byteArrayOf(9, 9, 9, 9)))
        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Pod in use"))
        assertThat(O5RegistrationData.get(controllerId)).isEqualTo(inUse)
        verify(secureO5RegistrationStorage, times(1)).persistEntry(any(), any())
    }

    @Test
    fun `with a pod in use its own key and the certificate of another controller can be imported`() {
        val vm = newViewModel()
        val controllerId = 11223344L
        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        aPodPairedWith(controllerId)

        vm.onInputChanged(packedCredential(controllerId))
        vm.importCurrentInput()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(controllerId))

        vm.onInputChanged(packedCredential(5L, privateKey = byteArrayOf(9, 9, 9, 9)))
        vm.importCurrentInput()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(5L))
    }

    /** A settings import on a new phone brings the pod without its certificate. */
    @Test
    fun `the missing certificate of the pod in use can be imported`() {
        val vm = newViewModel()
        aPodPairedWith(11223344L)

        vm.onInputChanged(packedCredential(11223344L))
        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(11223344L))
        assertThat(O5RegistrationData.contains(11223344L)).isTrue()
    }

    @Test
    fun `a certificate that cannot be saved is reported and not used`() {
        whenever(secureO5RegistrationStorage.persistEntry(any(), any())).thenReturn(false)
        val vm = newViewModel()

        assertThat(vm.importFromWebMessage(packedCredential(11223344L))).isFalse()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Not saved"))
        assertThat(vm.installedCredentials.value).isEmpty()
        assertThat(O5RegistrationData.contains(11223344L)).isFalse()
    }

    @Test
    fun `a certificate that cannot be saved leaves the one before it in use`() {
        val vm = newViewModel()
        vm.onInputChanged(packedCredential(11223344L))
        vm.importCurrentInput()
        val before = O5RegistrationData.get(11223344L)!!
        whenever(secureO5RegistrationStorage.persistEntry(any(), any())).thenReturn(false)

        vm.onInputChanged(packedCredential(11223344L, privateKey = byteArrayOf(9, 9, 9, 9)))
        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Not saved"))
        assertThat(O5RegistrationData.get(11223344L)).isEqualTo(before)
    }

    @Test
    fun `a controller id written as a JSON number is read as its digits`() {
        val vm = newViewModel()
        vm.onInputChanged("""{"controllerId":4243,"privateKey":"0102","publicKey":"0304","intermediateCA":"AQID","tlsCertificate":"BAUG"}""")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(4243L))
    }

    @Test
    fun `importCurrentInput installs and persists a well-formed certificate JSON`() {
        val vm = newViewModel()
        vm.onInputChanged("""  {"controllerId":"4242","privateKey":"0102","publicKey":"0304","intermediateCA":"AQID","tlsCertificate":"BAUG"}  """)

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(4242L))
        val installed = O5RegistrationData.get(4242L)!!
        assertThat(installed.privateKeyHex).isEqualTo("0102")
        assertThat(installed.tlsCertificateBase64).isEqualTo("BAUG")
        assertThat(O5RegistrationData.source(4242L)).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
        verify(secureO5RegistrationStorage).persistEntry(installed, O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `importCurrentInput fails and persists nothing when the text starts like JSON but is not JSON`() {
        val vm = newViewModel()
        vm.onInputChanged("{ this is not json")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not parse that certificate"))
        assertThat(vm.inputText.value).isEqualTo("{ this is not json")
        verify(secureO5RegistrationStorage, never()).persistEntry(any(), any())
    }

    @Test
    fun `importCurrentInput fails when a packed string has a controller id but bad keys`() {
        val vm = newViewModel()
        vm.onInputChanged("123|not base64!!|AQID||")

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not parse that certificate"))
        assertThat(O5RegistrationData.contains(123L)).isFalse()
    }

    @Test
    fun `importCurrentInput tells the user to paste first when the input is blank`() {
        val vm = newViewModel()

        vm.importCurrentInput()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Paste a certificate string first"))
    }

    @Test
    fun `importFromWebMessage returns true and installs a good certificate`() {
        val vm = newViewModel()
        val controllerId = 31415926L

        assertThat(vm.importFromWebMessage(" ${packedCredential(controllerId)} ")).isTrue()

        assertThat(vm.importResult.value).isEqualTo(ImportResult.Success(controllerId))
        assertThat(vm.installedCredentials.value.map { it.controllerId }).containsExactly(controllerId)
    }

    @Test
    fun `importFromWebMessage returns false for an empty or bad message`() {
        val vm = newViewModel()

        assertThat(vm.importFromWebMessage("  ")).isFalse()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Empty certificate received"))

        assertThat(vm.importFromWebMessage("garbage")).isFalse()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not parse that certificate"))
        verify(secureO5RegistrationStorage, never()).persistEntry(any(), any())
    }

    @Test
    fun `importError shows the message of the error, or a default text`() {
        val vm = newViewModel()

        vm.importError(IllegalStateException("WebView crashed"))
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("WebView crashed"))

        vm.importError(RuntimeException())
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("Could not import"))
    }

    @Test
    fun `installedCredentials shows certificates that were installed before the screen opened`() {
        O5RegistrationData.install(
            O5RegistrationData(77L, "0102", "0304", "", ""),
            O5RegistrationData.O5RegistrationSource.BUILT_IN
        )

        val vm = newViewModel()

        assertThat(vm.installedCredentials.value).containsExactly(
            InstalledCredentialRow(77L, O5RegistrationData.O5RegistrationSource.BUILT_IN)
        )
    }

    @Test
    fun `canRemoveCertificate follows the pod state and clears the blocked message when the pod is gone`() {
        podStateManager.activationProgress = ActivationProgress.COMPLETED
        val vm = newViewModel()
        assertThat(vm.canRemoveCertificate.value).isFalse()
        vm.removeCredential(1L)
        assertThat(vm.importResult.value).isEqualTo(ImportResult.RemoveBlocked)

        podStateManager.reset()
        podStateUpdates.value = "no pod"

        assertThat(vm.canRemoveCertificate.value).isTrue()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.None)
    }

    @Test
    fun `a pod state change does not clear a message that is not the blocked message`() {
        val vm = newViewModel()
        vm.importError(IllegalStateException("boom"))

        podStateUpdates.value = "changed"

        assertThat(vm.canRemoveCertificate.value).isTrue()
        assertThat(vm.importResult.value).isEqualTo(ImportResult.Failure("boom"))
    }

    @Test
    fun `formatControllerId writes eight upper-case hex digits`() {
        assertThat(formatControllerId(0xABCL)).isEqualTo("0x00000ABC")
        assertThat(formatControllerId(0xDEADBEEFL)).isEqualTo("0xDEADBEEF")
    }
}
