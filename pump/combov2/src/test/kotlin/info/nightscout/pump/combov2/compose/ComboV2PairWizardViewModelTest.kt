package info.nightscout.pump.combov2.compose

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.ResourceHelper
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.base.PAIRING_PIN_SIZE
import info.nightscout.comboctl.base.ProgressReport
import info.nightscout.pump.combov2.ComboV2Plugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class ComboV2PairWizardViewModelTest {

    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var rh: ResourceHelper

    private val combov2Plugin: ComboV2Plugin = mock()

    private lateinit var sut: ComboV2PairWizardViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(StandardTestDispatcher())
        // The uiState field is combine(...).stateIn(viewModelScope, WhileSubscribed, default): the 3 plugin flows
        // must be non-null to build the combine, but with no collector the combine never runs (uiState stays default).
        whenever(combov2Plugin.driverStateUIFlow).thenReturn(MutableStateFlow(ComboV2Plugin.DriverState.NotInitialized))
        whenever(combov2Plugin.pairingProgressUiFlow).thenReturn(emptyFlow<ProgressReport>())
        whenever(combov2Plugin.previousPairingAttemptFailedFlow).thenReturn(MutableStateFlow(false))
        sut = ComboV2PairWizardViewModel(aapsLogger, rh, combov2Plugin)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default uiState reports the driver as not initialized`() {
        val state = sut.uiState.value
        assertThat(state.phase).isEqualTo(PairWizardPhase.DriverNotInitialized)
        assertThat(sut.pinField.text.toString()).isEmpty()
    }

    @Test
    fun `submitPin rejects an incomplete PIN`() {
        assertThat(sut.submitPin()).isFalse()

        sut.pinField.setTextAndPlaceCursorAtEnd("123") // fewer than PAIRING_PIN_SIZE digits
        assertThat(sut.submitPin()).isFalse()
    }

    @Test
    fun `submitPin accepts a full-length PIN`() {
        sut.pinField.setTextAndPlaceCursorAtEnd("1".repeat(PAIRING_PIN_SIZE))

        assertThat(sut.submitPin()).isTrue()
        assertThat(sut.pinField.text.toString()).isEmpty()
    }

    @Test
    fun `a new pairing starts with an empty PIN`() {
        sut.pinField.setTextAndPlaceCursorAtEnd("123")

        sut.startPairing()

        assertThat(sut.pinField.text.toString()).isEmpty()
    }
}
