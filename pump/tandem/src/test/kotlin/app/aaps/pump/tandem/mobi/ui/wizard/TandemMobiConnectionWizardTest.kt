package app.aaps.pump.tandem.mobi.ui.wizard

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BlePreCheckResult
import app.aaps.core.ui.compose.LocalMetroViewModelFactory
import app.aaps.pump.tandem.R
import com.google.common.truth.Truth.assertThat
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.jupiter.api.Disabled
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.reflect.KClass
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [TandemPairWizardHost], run on the JVM with Robolectric (no emulator).
 *
 * The host gets its view model through `metroViewModel()`. The test gives it a Mockito mock of
 * [TandemMobiConnectionWizardViewModel] through [LocalMetroViewModelFactory] and its own
 * [ViewModelStore], so no view model goes from one test to the next. The `state` of the mock is a real
 * [MutableStateFlow]. [BlePreCheck] is a mock too, so the test can say whether Bluetooth is ready.
 *
 * The test checks the BLE check before the wizard, the choice of the first screen (existing pump or
 * introduction), the pump removal and the progress bar at the top for each step.
 *
 * The screen size is a normal phone. The complete screen does not scroll, so on the small default
 * Robolectric screen its finish button is below the visible area and a click does not reach it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TandemMobiConnectionWizardTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val vm: TandemMobiConnectionWizardViewModel = mock()
    private val state = MutableStateFlow(TandemMobiWizardState())
    private val blePreCheck: BlePreCheck = mock()

    private val viewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }
    private val factory = TestMetroViewModelFactory(mapOf(TandemMobiConnectionWizardViewModel::class to { vm }))

    private var finishCount = 0

    /** The callback that the host gives to the pump removal. The test calls it when the removal is done. */
    private var removalDone: (() -> Unit)? = null

    private val pump = ScannedDevice(address = "AA:BB:CC:DD:EE:01", name = "Mobi 1234", rssi = -50, device = mock<BluetoothDevice>())

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        whenever(vm.state).thenReturn(state)
        whenever(blePreCheck.checkBleReady()).thenReturn(BlePreCheckResult.READY)
        doAnswer { call ->
            @Suppress("UNCHECKED_CAST")
            removalDone = call.arguments[0] as () -> Unit
        }.whenever(vm).tearDownExistingPump(any())
        doAnswer { call ->
            val device = call.arguments[0] as ScannedDevice
            state.update { it.copy(deviceAddress = device.address, deviceName = device.name) }
        }.whenever(vm).onDeviceSelectedFromList(any())
    }

    private fun setContent() {
        compose.setContent {
            CompositionLocalProvider(
                LocalMetroViewModelFactory provides factory,
                LocalViewModelStoreOwner provides viewModelStoreOwner
            ) {
                TandemPairWizardHost(blePreCheck = blePreCheck, onFinish = { finishCount++ })
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun waitForText(value: String) {
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertProgress(value: Float) {
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(value, 0f..1f))).assertExists()
    }

    // BLE check

    // @Disabled("Some problem needs to be checked")
    // @Ignore
    // @Test
    // fun `when Bluetooth is off the host shows the message and OK closes the wizard`() {
    //     whenever(blePreCheck.checkBleReady()).thenReturn(BlePreCheckResult.BLE_NOT_ENABLED)
    //     setContent()
    //
    //     waitForText(text(Rco.string.ble_not_enabled))
    //     compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertDoesNotExist()
    //
    //     compose.onNodeWithText(text(Rco.string.ok)).performClick()
    //     compose.waitForIdle()
    //
    //     assertThat(finishCount).isEqualTo(1)
    //     verify(vm, never()).initializeBLEScanner(anyOrNull())
    // }

    @Test
    fun `when Bluetooth is ready the host sets up the scanner and shows the introduction`() {
        setContent()

        waitForText(text(R.string.tandem_wizard_intro_title))
        verify(vm).initializeBLEScanner(anyOrNull())
        verify(vm, never()).loadExistingPumpInfo()
        assertProgress(0f)
    }

    // Existing pump

    @Test
    fun `with a paired pump the host loads it and starts on the existing pump screen`() {
        whenever(vm.hasExistingPairing()).thenReturn(true)
        state.update { it.copy(existingPumpName = "Old Mobi", existingPumpSerial = "90005555") }
        setContent()

        waitForText(text(R.string.tandem_wizard_existing_pump_title))
        verify(vm).loadExistingPumpInfo()
        compose.onNodeWithText("Old Mobi").assertIsDisplayed()
        compose.onNodeWithText("90005555").assertIsDisplayed()
    }

    @Test
    fun `continue on the existing pump starts the removal and shows the introduction`() {
        whenever(vm.hasExistingPairing()).thenReturn(true)
        setContent()
        waitForText(text(R.string.tandem_wizard_existing_pump_continue))

        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_continue)).performClick()
        compose.waitForIdle()

        verify(vm).onConfirmRemoveExistingPump()
        verify(vm).tearDownExistingPump(any())
        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertIsDisplayed()

        compose.runOnUiThread { removalDone!!.invoke() }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertIsDisplayed()
        assertThat(finishCount).isEqualTo(0)
    }

    @Test
    fun `cancel on the existing pump closes the wizard without a removal`() {
        whenever(vm.hasExistingPairing()).thenReturn(true)
        setContent()
        waitForText(text(R.string.tandem_wizard_existing_pump_cancel))

        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_cancel)).performClick()
        compose.waitForIdle()

        assertThat(finishCount).isEqualTo(1)
        verify(vm, never()).tearDownExistingPump(any())
    }

    /**
     * The removal ends some seconds after the click (`TandemPumpRemoval.removePump` waits for the
     * disconnect). The host then goes to the introduction again, also when the user has already gone on.
     */
    @Test
    fun `the end of the pump removal does not take the user back when the user has gone on`() {
        whenever(vm.hasExistingPairing()).thenReturn(true)
        setContent()
        waitForText(text(R.string.tandem_wizard_existing_pump_continue))
        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_continue)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tandem_wizard_begin_pairing)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ble_config_scan_start)).assertIsDisplayed()

        compose.runOnUiThread { removalDone!!.invoke() }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ble_config_scan_start)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertDoesNotExist()
    }

    // Progress and pairing manager

    @Test
    fun `the progress bar moves with each step and picking a pump makes a pairing manager`() {
        state.update { it.copy(scannedDevices = listOf(pump)) }
        setContent()
        waitForText(text(R.string.tandem_wizard_begin_pairing))
        assertProgress(0f)

        compose.onNodeWithText(text(R.string.tandem_wizard_begin_pairing)).performClick()
        compose.waitForIdle()
        assertProgress(0.25f)
        verify(vm).startDeviceScan()

        compose.onNodeWithText(pump.name).performClick()
        compose.waitForIdle()
        assertProgress(0.5f)
        verify(vm).createPairingManager(pump.address)

        state.update { it.copy(enteredPIN = "123456") }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tandem_wizard_connect)).performClick()
        compose.waitForIdle()
        assertProgress(0.75f)
        verify(vm).startPairingWithCode("123456")

        state.update { it.copy(pairingStatus = 100, pairedPumpName = "New Mobi") }
        compose.waitForIdle()
        assertProgress(1f)
        compose.onNodeWithText("New Mobi").assertIsDisplayed()

        compose.onNodeWithText(text(R.string.tandem_wizard_finish)).performClick()
        assertThat(finishCount).isEqualTo(1)
    }
}

/** Gives the mocked view model to `metroViewModel()`. */
private class TestMetroViewModelFactory(
    override val viewModelProviders: Map<KClass<out ViewModel>, () -> ViewModel>
) : MetroViewModelFactory() {

    override val assistedFactoryProviders: Map<KClass<out ViewModel>, () -> ViewModelAssistedFactory> = emptyMap()

    override val manualAssistedFactoryProviders:
        Map<KClass<out ManualViewModelAssistedFactory>, () -> ManualViewModelAssistedFactory> = emptyMap()
}
