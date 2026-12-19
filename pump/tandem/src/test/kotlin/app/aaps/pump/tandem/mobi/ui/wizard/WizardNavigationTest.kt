package app.aaps.pump.tandem.mobi.ui.wizard

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.events.PairingError
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [WizardNavHost], run on the JVM with Robolectric (no emulator).
 *
 * The view model is a Mockito mock. Its `state` is a real [MutableStateFlow] that the test changes, as
 * the real view model does when the pump answers. The calls that change the state in the real view
 * model (PIN entry, retry, edit PIN, rescan) are stubbed to make the same change, so the navigation
 * sees the same state as in the app. All other calls are checked with `verify`.
 *
 * The test makes its own [NavHostController] and reads the current route from it. System Back goes
 * through the [OnBackPressedDispatcher] of the test activity. The Bluetooth permission request goes to a
 * fake [ActivityResultRegistry], which answers at once with the result that the test sets.
 *
 * The screen size is a normal phone. The complete screen does not scroll, so on the small default
 * Robolectric screen its finish button is below the visible area and a click does not reach it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class WizardNavigationTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val vm: TandemMobiConnectionWizardViewModel = mock()
    private val state = MutableStateFlow(TandemMobiWizardState())

    private lateinit var nav: NavHostController
    private lateinit var backDispatcher: OnBackPressedDispatcher
    private val registry = FakeRegistry()
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = registry
    }

    private var finishCount = 0
    private var disconnectCount = 0
    private val pairingManagers = mutableListOf<String>()

    private val pump = ScannedDevice(address = "AA:BB:CC:DD:EE:01", name = "Mobi 1234", rssi = -50, device = mock<BluetoothDevice>())

    /** Answers each permission request at once with [answer]. */
    private class FakeRegistry : ActivityResultRegistry() {

        var answer: Map<String, Boolean> = emptyMap()
        val requested = mutableListOf<Any?>()

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            requested.add(input)
            dispatchResult(requestCode, answer)
        }
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        whenever(vm.state).thenReturn(state)
        doAnswer { call ->
            val pin = (call.arguments[0] as String).filter { it.isDigit() }.take(6)
            state.update { it.copy(enteredPIN = pin) }
        }.whenever(vm).onPINChanged(any())
        doAnswer { state.update { it.copy(pairingError = null) } }.whenever(vm).onEditPIN()
        doAnswer { state.update { it.copy(pairingError = null) } }.whenever(vm).onRetryPairing()
        doAnswer { state.update { it.copy(pairingError = null, enteredPIN = "", deviceAddress = "", deviceName = "") } }
            .whenever(vm).onCancelAndRescan()
        doAnswer { call ->
            val device = call.arguments[0] as ScannedDevice
            state.update { it.copy(deviceAddress = device.address, deviceName = device.name) }
        }.whenever(vm).onDeviceSelectedFromList(any())
        grantBlePermissions()
    }

    private fun grantBlePermissions() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun denyBlePermissions() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun setContent(start: String = WizardRoutes.INTRODUCTION) {
        compose.setContent {
            nav = rememberNavController()
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                MaterialTheme {
                    WizardNavHost(
                        navController = nav,
                        viewModel = vm,
                        startDestination = start,
                        onFinish = { finishCount++ },
                        onCreatePairingManager = { pairingManagers.add(it) },
                        onRequestPumpDisconnect = { disconnectCount++ }
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun route(): String? = compose.runOnIdle { nav.currentDestination?.route }

    private fun hasPrevious(): Boolean = compose.runOnIdle { nav.previousBackStackEntry != null }

    private fun navigate(vararg routes: String) {
        compose.runOnUiThread { routes.forEach { nav.navigate(it) } }
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.runOnUiThread { backDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun click(id: Int) {
        compose.onNode(hasText(text(id)) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** Goes from the introduction to the PIN screen as the user does: begin, then pick the pump. */
    private fun goToPinScreen() {
        state.update { it.copy(scannedDevices = listOf(pump)) }
        click(R.string.tandem_wizard_begin_pairing)
        compose.onNodeWithText(pump.name).performClick()
        compose.waitForIdle()
    }

    // Start

    @Test
    fun `the wizard starts on the introduction by default`() {
        setContent()

        assertThat(route()).isEqualTo(WizardRoutes.INTRODUCTION)
        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertIsDisplayed()
    }

    @Test
    fun `a re-pairing state shows the re-pairing title on the introduction`() {
        state.update { it.copy(isRePairing = true) }
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_repair_title)).assertIsDisplayed()
    }

    // Existing pump

    @Test
    fun `the existing pump screen shows the pump from the state`() {
        state.update { it.copy(existingPumpName = "Old Mobi", existingPumpSerial = "90005555", existingPumpAddress = "11:22:33:44:55:66") }
        setContent(WizardRoutes.EXISTING_PUMP)

        compose.onNodeWithText("Old Mobi").assertIsDisplayed()
        compose.onNodeWithText("90005555").assertIsDisplayed()
        compose.onNodeWithText("11:22:33:44:55:66").assertIsDisplayed()
    }

    @Test
    fun `continue on the existing pump removes it and goes to the introduction with no way back`() {
        setContent(WizardRoutes.EXISTING_PUMP)

        click(R.string.tandem_wizard_existing_pump_continue)

        verify(vm).onConfirmRemoveExistingPump()
        assertThat(disconnectCount).isEqualTo(1)
        assertThat(route()).isEqualTo(WizardRoutes.INTRODUCTION)
        assertThat(hasPrevious()).isFalse()
        assertThat(finishCount).isEqualTo(0)
    }

    @Test
    fun `cancel on the existing pump keeps it and closes the wizard`() {
        setContent(WizardRoutes.EXISTING_PUMP)

        click(R.string.tandem_wizard_existing_pump_cancel)

        verify(vm).onCancelRemoveExistingPump()
        verify(vm, never()).onConfirmRemoveExistingPump()
        assertThat(disconnectCount).isEqualTo(0)
        assertThat(finishCount).isEqualTo(1)
    }

    // Device list and permissions

    @Test
    fun `begin pairing opens the device list and starts a scan when the permissions are granted`() {
        setContent()

        click(R.string.tandem_wizard_begin_pairing)

        assertThat(route()).isEqualTo(WizardRoutes.DEVICE_LIST)
        verify(vm).startDeviceScan()
        assertThat(registry.requested).isEmpty()
    }

    @Test
    fun `with no permissions the wizard asks for them and scans when the user grants them`() {
        denyBlePermissions()
        registry.answer = mapOf(Manifest.permission.BLUETOOTH_SCAN to true, Manifest.permission.BLUETOOTH_CONNECT to true)
        setContent()

        click(R.string.tandem_wizard_begin_pairing)

        assertThat(registry.requested).hasSize(1)
        @Suppress("UNCHECKED_CAST")
        assertThat((registry.requested[0] as Array<String>).toList())
            .containsExactly(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        verify(vm).startDeviceScan()
        verify(vm, never()).onBlePermissionDenied()
    }

    @Test
    fun `with one permission refused the wizard does not scan and tells the view model`() {
        denyBlePermissions()
        registry.answer = mapOf(Manifest.permission.BLUETOOTH_SCAN to true, Manifest.permission.BLUETOOTH_CONNECT to false)
        setContent()

        click(R.string.tandem_wizard_begin_pairing)

        verify(vm).onBlePermissionDenied()
        verify(vm, never()).startDeviceScan()
    }

    @Test
    fun `the scan state of the view model is shown on the device list and stop scan stops it`() {
        state.update { it.copy(isScanning = true) }
        setContent()
        click(R.string.tandem_wizard_begin_pairing)

        compose.onNodeWithText(text(R.string.ble_config_scanning)).assertIsDisplayed()
        click(R.string.ble_config_scan_stop)

        verify(vm).stopDeviceScan()
    }

    @Test
    fun `back on the device list closes the wizard`() {
        setContent()
        click(R.string.tandem_wizard_begin_pairing)

        compose.onNodeWithText("Back").performClick()

        assertThat(finishCount).isEqualTo(1)
    }

    @Test
    fun `picking a pump saves it, makes a pairing manager and opens the PIN screen`() {
        setContent()

        goToPinScreen()

        verify(vm).onDeviceSelectedFromList(pump)
        assertThat(pairingManagers).containsExactly(pump.address)
        assertThat(route()).isEqualTo(WizardRoutes.ENTER_PIN)
        compose.onNodeWithText(context.getString(R.string.tandem_wizard_selected_device, pump.name, pump.address)).assertIsDisplayed()
    }

    // PIN

    @Test
    fun `a full PIN starts the pairing with that PIN and opens the pairing screen`() {
        setContent()
        goToPinScreen()

        compose.onNode(hasSetTextAction()).performTextInput("123456")
        click(R.string.tandem_wizard_connect)

        verify(vm).onPINChanged("123456")
        verify(vm).startPairingWithCode("123456")
        assertThat(route()).isEqualTo(WizardRoutes.PAIRING)
        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_title)).assertIsDisplayed()
    }

    @Test
    fun `a short PIN does not start the pairing`() {
        setContent()
        goToPinScreen()

        compose.onNode(hasSetTextAction()).performTextInput("123")
        compose.onNode(hasText(text(R.string.tandem_wizard_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()

        verify(vm, never()).startPairingWithCode(any())
        assertThat(route()).isEqualTo(WizardRoutes.ENTER_PIN)
    }

    @Test
    fun `back to scan on the PIN screen goes back to the device list and scans again`() {
        setContent()
        goToPinScreen()

        click(R.string.tandem_wizard_back_to_scan)

        assertThat(route()).isEqualTo(WizardRoutes.DEVICE_LIST)
        verify(vm, times(2)).startDeviceScan()
    }

    @Test
    fun `system back on the PIN screen goes back to the device list`() {
        setContent()
        goToPinScreen()

        systemBack()

        assertThat(route()).isEqualTo(WizardRoutes.DEVICE_LIST)
    }

    // Pairing

    @Test
    fun `the pairing screen shows the progress from the view model`() {
        setContent()
        navigate(WizardRoutes.DEVICE_LIST, WizardRoutes.ENTER_PIN, WizardRoutes.PAIRING)

        state.update { it.copy(pairingStatus = 40) }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_waiting_code)).assertIsDisplayed()

        state.update { it.copy(pairingStatus = 80, pairingLabel = "Reading info") }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_getting_info)).assertIsDisplayed()
        compose.onNodeWithText("Reading info").assertIsDisplayed()
        assertThat(route()).isEqualTo(WizardRoutes.PAIRING)
    }

    @Test
    fun `a finished pairing opens the complete screen and clears the steps behind it`() {
        setContent()
        navigate(WizardRoutes.DEVICE_LIST, WizardRoutes.ENTER_PIN, WizardRoutes.PAIRING)

        state.update {
            it.copy(
                pairingStatus = 100,
                pairedPumpName = "New Mobi",
                pairedPumpSerial = "90007777",
                pairedPumpApiVersion = TandemPumpApiVersion.VERSION_3_5_MOBI
            )
        }
        compose.waitForIdle()

        assertThat(route()).isEqualTo(WizardRoutes.COMPLETE)
        assertThat(hasPrevious()).isFalse()
        compose.onNodeWithText("New Mobi").assertIsDisplayed()
        compose.onNodeWithText("90007777").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pump_closed_loop_supported)).assertIsDisplayed()
    }

    @Test
    fun `finish on the complete screen closes the wizard`() {
        setContent(WizardRoutes.COMPLETE)

        click(R.string.tandem_wizard_finish)

        assertThat(finishCount).isEqualTo(1)
    }

    @Test
    fun `a pairing error opens the error screen`() {
        setContent()
        navigate(WizardRoutes.DEVICE_LIST, WizardRoutes.ENTER_PIN, WizardRoutes.PAIRING)

        state.update { it.copy(pairingError = PairingError.ConnectionTimeout, retryCount = 2) }
        compose.waitForIdle()

        assertThat(route()).isEqualTo(WizardRoutes.ERROR)
        compose.onNodeWithText(text(R.string.tandem_wizard_error_timeout)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.tandem_wizard_retry_count, 2)).assertIsDisplayed()
    }

    @Test
    fun `an error that is already set when the pairing screen opens goes to the error screen at once`() {
        state.update { it.copy(pairingError = PairingError.BluetoothError) }
        setContent()

        navigate(WizardRoutes.DEVICE_LIST, WizardRoutes.ENTER_PIN, WizardRoutes.PAIRING)

        assertThat(route()).isEqualTo(WizardRoutes.ERROR)
        compose.onNodeWithText(text(R.string.tandem_wizard_error_bluetooth)).assertIsDisplayed()
    }

    @Test
    fun `the error screen without an error in the state shows the unknown error`() {
        setContent()

        navigate(WizardRoutes.ERROR)

        compose.onNodeWithText(text(R.string.tandem_wizard_error_unknown)).assertIsDisplayed()
    }

    // Error actions

    private fun goToErrorScreen(error: PairingError) {
        setContent()
        navigate(WizardRoutes.DEVICE_LIST, WizardRoutes.ENTER_PIN, WizardRoutes.PAIRING)
        state.update { it.copy(pairingError = error) }
        compose.waitForIdle()
        assertThat(route()).isEqualTo(WizardRoutes.ERROR)
    }

    @Test
    fun `edit PIN after a wrong PIN goes back to the PIN screen`() {
        goToErrorScreen(PairingError.IncorrectPIN)

        click(R.string.tandem_wizard_edit_pin)

        verify(vm).onEditPIN()
        assertThat(route()).isEqualTo(WizardRoutes.ENTER_PIN)
    }

    @Test
    fun `retry goes back to the pairing screen and stays there`() {
        goToErrorScreen(PairingError.ConnectionTimeout)

        click(R.string.tandem_wizard_retry)

        verify(vm).onRetryPairing()
        assertThat(route()).isEqualTo(WizardRoutes.PAIRING)
    }

    @Test
    fun `a second error after a retry opens the error screen again`() {
        goToErrorScreen(PairingError.ConnectionTimeout)
        click(R.string.tandem_wizard_retry)

        state.update { it.copy(pairingError = PairingError.BluetoothError) }
        compose.waitForIdle()

        assertThat(route()).isEqualTo(WizardRoutes.ERROR)
        compose.onNodeWithText(text(R.string.tandem_wizard_error_bluetooth)).assertIsDisplayed()
    }

    @Test
    fun `cancel and rescan goes back to the device list and scans again`() {
        goToErrorScreen(PairingError.UnknownError)

        click(R.string.tandem_wizard_cancel_rescan)

        verify(vm).onCancelAndRescan()
        assertThat(route()).isEqualTo(WizardRoutes.DEVICE_LIST)
        // The device list was never shown before (the test jumped over it), so this is the scan on return.
        verify(vm).startDeviceScan()
    }

    @Test
    fun `system back on the error screen comes back to the error screen while the error is set`() {
        goToErrorScreen(PairingError.ConnectionTimeout)

        systemBack()

        assertThat(route()).isEqualTo(WizardRoutes.ERROR)
        compose.onNodeWithText(text(R.string.tandem_wizard_error_timeout)).assertIsDisplayed()
    }
}
