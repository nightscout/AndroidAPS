package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.mobi.ui.wizard.ScannedDevice
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [DeviceListScreen], run on the JVM with Robolectric (no emulator).
 *
 * The test holds the scan state (scanning or not, the found devices, the selected pump) in Compose
 * states and changes them as the view model does during a scan. It counts the start and stop calls and
 * records the device that the user picked. The [BluetoothDevice] in each [ScannedDevice] is a mock, as
 * the screen only shows the name, the address and the signal strength.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DeviceListScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var devices by mutableStateOf<List<ScannedDevice>>(emptyList())
    private var isScanning by mutableStateOf(false)
    private var selectedAddress by mutableStateOf("")
    private var selectedName by mutableStateOf("")

    private var startCount = 0
    private var stopCount = 0
    private var backCount = 0
    private val picked = mutableListOf<ScannedDevice>()

    private val strong = ScannedDevice(address = "AA:AA:AA:AA:AA:01", name = "Mobi strong", rssi = -45, device = mock())
    private val medium = ScannedDevice(address = "AA:AA:AA:AA:AA:02", name = "Mobi medium", rssi = -65, device = mock(), isCurrentlySelected = true)
    private val weak = ScannedDevice(address = "AA:AA:AA:AA:AA:03", name = "Mobi weak", rssi = -90, device = mock())

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                DeviceListScreen(
                    scannedDevices = devices,
                    isScanning = isScanning,
                    currentlySelectedAddress = selectedAddress,
                    currentlySelectedName = selectedName,
                    onStartScan = { startCount++ },
                    onStopScan = { stopCount++ },
                    onDeviceSelected = { picked.add(it) },
                    onBack = { backCount++ }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `the screen starts a scan one time when it opens`() {
        setContent()

        assertThat(startCount).isEqualTo(1)

        isScanning = true
        compose.waitForIdle()
        isScanning = false
        compose.waitForIdle()

        assertThat(startCount).isEqualTo(1)
    }

    @Test
    fun `while it scans the screen shows the stop button and the busy indicator`() {
        isScanning = true
        setContent()

        compose.onNodeWithText(text(R.string.ble_config_scanning)).assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ble_config_scan_start)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ble_config_no_devices)).assertDoesNotExist()
    }

    @Test
    fun `stop scan stops the scan`() {
        isScanning = true
        setContent()

        compose.onNodeWithText(text(R.string.ble_config_scan_stop)).performClick()

        assertThat(stopCount).isEqualTo(1)
    }

    @Test
    fun `a scan that found nothing shows the no devices text and start scan scans again`() {
        setContent()

        compose.onNodeWithText(text(R.string.ble_config_no_devices)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ble_config_scanning)).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.ble_config_scan_start)).performClick()

        assertThat(startCount).isEqualTo(2)
    }

    @Test
    fun `found devices are shown with name, address and signal strength`() {
        isScanning = true
        setContent()

        devices = listOf(strong, medium, weak)
        compose.waitForIdle()

        for (device in listOf(strong, medium, weak)) {
            compose.onNodeWithText(device.name).assertIsDisplayed()
            compose.onNodeWithText(device.address).assertIsDisplayed()
            compose.onNodeWithText("${device.rssi} dBm").assertIsDisplayed()
        }
        compose.onNodeWithText(text(R.string.ble_config_no_devices)).assertDoesNotExist()
    }

    @Test
    fun `only the pump that is paired now is marked as selected`() {
        devices = listOf(strong, medium)
        setContent()

        compose.onAllNodes(hasText("(selected)")).assertCountEquals(1)
    }

    @Test
    fun `a click on a device picks that device`() {
        devices = listOf(strong, medium, weak)
        setContent()

        compose.onNodeWithText(weak.name).performClick()

        assertThat(picked).containsExactly(weak)
    }

    @Test
    fun `the selected pump is shown at the top when there is one`() {
        setContent()
        compose.onNodeWithText(text(R.string.tandem_ble_config_selected_pump_title)).assertDoesNotExist()

        selectedAddress = "AA:AA:AA:AA:AA:09"
        selectedName = "Old Mobi"
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.tandem_ble_config_selected_pump_title)).assertIsDisplayed()
        compose.onNodeWithText("Old Mobi").assertIsDisplayed()
        compose.onNodeWithText("AA:AA:AA:AA:AA:09").assertIsDisplayed()
    }

    @Test
    fun `back leaves the screen`() {
        setContent()

        compose.onNodeWithText("Back").performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(picked).isEmpty()
    }
}
