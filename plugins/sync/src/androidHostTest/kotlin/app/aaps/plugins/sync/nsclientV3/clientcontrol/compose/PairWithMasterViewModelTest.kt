package app.aaps.plugins.sync.nsclientV3.clientcontrol.compose

import app.aaps.core.interfaces.scenes.ClientControlSendResult
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.clientcontrol.MasterPairing
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingPayload
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientControlPublisher
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientPairingRepository
import app.aaps.plugins.sync.nsclientV3.clientcontrol.PairingOfferFetcher
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Unit test for [PairWithMasterViewModel].
 *
 * Its init is no longer synchronous: [ClientPairingRepository.currentPairing] suspends, so the state
 * starts at Fetching and resolves afterwards - `createViewModel` drains that. The rest of the async
 * work (onPinEntered / confirmPair / unpair) is dispatched on viewModelScope, and a
 * StandardTestDispatcher-as-Main keeps those bodies parked, so a test can still assert the
 * deterministic synchronous transition before advancing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PairWithMasterViewModelTest {

    @Mock private lateinit var repository: ClientPairingRepository
    @Mock private lateinit var publisher: ClientControlPublisher
    @Mock private lateinit var fetcher: PairingOfferFetcher
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var nsClient: NsClient

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        whenever(nsClient.clientRole).thenReturn(MutableStateFlow(ClientRole.Admin))
        // StandardTestDispatcher does NOT auto-run viewModelScope.launch bodies (no advanceUntilIdle),
        // so onPinEntered/confirmPair only apply their synchronous prelude.
        Dispatchers.setMain(StandardTestDispatcher())
        // runTest drains anything still parked when the test body ends, so the fetcher needs a
        // defined answer even for tests that only assert the synchronous transition. Unstubbed it
        // returns null, and the `when` over Result has no else branch.
        runBlocking { whenever(fetcher.findOfferForPin(any())).thenReturn(PairingOfferFetcher.Result.NoMatch) }
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /**
     * Builds the view model and lets its init block finish.
     *
     * The stored pairing is read asynchronously now - currentPairing() suspends, because the
     * repository takes a mutex across three preference reads - so the state starts at Fetching and
     * resolves to AlreadyPaired or PinEntry a moment later. StandardTestDispatcher parks that body
     * until the queue is drained, hence the advanceUntilIdle here rather than in every test.
     */
    private fun TestScope.createViewModel() =
        PairWithMasterViewModel(repository, publisher, fetcher, dateUtil, preferences, nsClient).also { advanceUntilIdle() }

    @Test
    fun `default state is PinEntry when not paired`() = runTest {
        // repository.currentPairing() returns null by default on the mock -> PinEntry
        val state = createViewModel().state.value

        assertThat(state).isEqualTo(PairWithMasterViewModel.UiState.PinEntry)
    }

    @Test
    fun `existing pairing yields AlreadyPaired`() = runTest {
        val pairing = MasterPairing(masterInstallId = "m1", clientId = "c1", masterSecretEnc = "enc")
        whenever(repository.currentPairing()).thenReturn(pairing)

        val state = createViewModel().state.value

        assertThat(state).isInstanceOf(PairWithMasterViewModel.UiState.AlreadyPaired::class.java)
        assertThat((state as PairWithMasterViewModel.UiState.AlreadyPaired).pairing).isEqualTo(pairing)
    }

    @Test
    fun `onPinEntered from PinEntry moves to Fetching synchronously`() = runTest {
        val sut = createViewModel()

        sut.onPinEntered("12345678")

        // The launch body (fetcher.findOfferForPin) is parked on the test dispatcher; only the
        // synchronous transition to Fetching is observable here.
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Fetching)
    }

    @Test
    fun `onPinEntered is ignored when not in PinEntry`() = runTest {
        val pairing = MasterPairing(masterInstallId = "m1", clientId = "c1", masterSecretEnc = "enc")
        whenever(repository.currentPairing()).thenReturn(pairing)
        val sut = createViewModel()

        sut.onPinEntered("12345678")

        assertThat(sut.state.value).isInstanceOf(PairWithMasterViewModel.UiState.AlreadyPaired::class.java)
    }

    @Test
    fun `resumePinEntry returns to PinEntry`() = runTest {
        val sut = createViewModel()
        sut.onPinEntered("12345678") // -> Fetching

        sut.resumePinEntry()

        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.PinEntry)
    }

    @Test
    fun `cancelConfirmation from non-Confirming state is a no-op`() = runTest {
        val sut = createViewModel() // PinEntry

        sut.cancelConfirmation()

        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.PinEntry)
    }

    @Test
    fun `unpair wipes the pairing and returns to PinEntry`() = runTest {
        val pairing = MasterPairing(masterInstallId = "m1", clientId = "c1", masterSecretEnc = "enc")
        whenever(repository.currentPairing()).thenReturn(pairing)
        val sut = createViewModel() // AlreadyPaired

        sut.unpair()
        // unpair() launches now: repository.unpair() takes the mutex, so it cannot run inline.
        advanceUntilIdle()

        verify(repository).unpair()
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.PinEntry)
    }

    /**
     * Drives the screen to [PairWithMasterViewModel.UiState.Confirming], which is the only state
     * `confirmPair` acts from.
     */
    private suspend fun offerIsWaiting(): PairingPayload {
        val payload = PairingPayload(masterInstallId = "m1", clientId = "c1", secretHex = "00".repeat(32), expiresAt = 99_000L)
        whenever(fetcher.findOfferForPin(any())).thenReturn(PairingOfferFetcher.Result.Success(payload))
        return payload
    }

    @Test
    fun `confirmPair says hello and reports Success when the pairing was stored`() = runTest {
        offerIsWaiting()
        whenever(repository.pair(any(), any())).thenReturn(true)
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        sut.confirmPair()
        advanceUntilIdle()

        // The hello with a key exchange: the PIN-offer secret is replaced right after pairing.
        verify(publisher).publishHello()
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Success)
    }

    /** Nightscout refused the hello, so the master will never hear from this phone: that is no Success. */
    @Test
    fun `confirmPair reports no Success when Nightscout refused the hello`() = runTest {
        offerIsWaiting()
        whenever(repository.pair(any(), any())).thenReturn(true)
        whenever(publisher.publishHello()).thenReturn(ClientControlSendResult.PublishFailed("HTTP 403", tokenRefused = true))
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        sut.confirmPair()
        advanceUntilIdle()

        verify(repository).unpair()
        verify(preferences, never()).put(eq(StringKey.GeneralInstanceName), any<String>())
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Error(PairWithMasterViewModel.ErrorReason.TokenNotUsable))
    }

    /** Only the network failed: the pairing is good, and the hello goes out again with the next connect. */
    @Test
    fun `confirmPair keeps the pairing when the hello failed for another reason`() = runTest {
        offerIsWaiting()
        whenever(repository.pair(any(), any())).thenReturn(true)
        whenever(publisher.publishHello()).thenReturn(ClientControlSendResult.PublishFailed("timeout"))
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        sut.confirmPair()
        advanceUntilIdle()

        verify(repository, never()).unpair()
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Success)
    }

    @Test
    fun `a token that cannot be used is the reason shown`() = runTest {
        whenever(fetcher.findOfferForPin(any())).thenReturn(PairingOfferFetcher.Result.TokenNotUsable)
        val sut = createViewModel()

        sut.onPinEntered("1234")
        advanceUntilIdle()

        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Error(PairWithMasterViewModel.ErrorReason.TokenNotUsable))
    }

    /** From the error the user opens the QR code scanner. Back from it the phone is paired, and the error is gone. */
    @Test
    fun `a pairing made with the scanner replaces the error`() = runTest {
        whenever(fetcher.findOfferForPin(any())).thenReturn(PairingOfferFetcher.Result.TokenNotUsable)
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        // Back without a pairing: the error stays.
        sut.refreshPairing()
        advanceUntilIdle()
        assertThat(sut.state.value).isInstanceOf(PairWithMasterViewModel.UiState.Error::class.java)

        val pairing = MasterPairing(masterInstallId = "m1", clientId = "c1", masterSecretEnc = "enc")
        whenever(repository.currentPairing()).thenReturn(pairing)
        sut.refreshPairing()
        advanceUntilIdle()
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.AlreadyPaired(pairing))
    }

    /** The name the phone was added with on the master travels in the PIN offer and becomes the instance name. */
    @Test
    fun `confirmPair takes the name from the master as the instance name`() = runTest {
        val payload = PairingPayload(masterInstallId = "m1", clientId = "c1", secretHex = "00".repeat(32), expiresAt = 99_000L, name = "Babička")
        whenever(fetcher.findOfferForPin(any())).thenReturn(PairingOfferFetcher.Result.Success(payload))
        whenever(repository.pair(any(), any())).thenReturn(true)
        whenever(preferences.get(StringKey.GeneralInstanceName)).thenReturn("")
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        sut.confirmPair()
        advanceUntilIdle()

        verify(preferences).put(StringKey.GeneralInstanceName, "Babicka")
    }

    /**
     * The repository refused to store the pairing (its key store would not keep the secret). The
     * screen must say so rather than show Success for a client the master will never hear from, and
     * no hello may go out.
     */
    @Test
    fun `confirmPair reports an error and sends no hello when the pairing was refused`() = runTest {
        offerIsWaiting()
        whenever(repository.pair(any(), any())).thenReturn(false)
        val sut = createViewModel()
        sut.onPinEntered("1234")
        advanceUntilIdle()

        sut.confirmPair()
        advanceUntilIdle()

        verify(publisher, never()).publishHello()
        verify(publisher, never()).publish(any())
        assertThat(sut.state.value).isEqualTo(PairWithMasterViewModel.UiState.Error(PairWithMasterViewModel.ErrorReason.SecretStoreFailed))
    }
}
