package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [ConnectionCompleteScreen], run on the JVM with Robolectric (no emulator).
 *
 * The test holds the API version of the paired pump in a Compose state. It changes it to check the
 * capability line that the screen shows for each kind of pump, and counts the finish clicks.
 *
 * The screen size is a normal phone. The screen does not scroll, so on the small default Robolectric
 * screen the finish button is below the visible area and a click does not reach it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ConnectionCompleteScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var apiVersion by mutableStateOf(TandemPumpApiVersion.Unknown)
    private var finishCount = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        compose.setContent {
            MaterialTheme {
                ConnectionCompleteScreen(
                    pumpSerial = "90001234",
                    pumpName = "Mobi 1234",
                    pumpApiVersion = apiVersion,
                    onFinish = { finishCount++ }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `the name and serial of the new pump are shown`() {
        compose.onNodeWithText("Mobi 1234").assertIsDisplayed()
        compose.onNodeWithText("90001234").assertIsDisplayed()
    }

    @Test
    fun `a Mobi pump can run a closed loop`() {
        apiVersion = TandemPumpApiVersion.VERSION_3_5_MOBI
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.tandem_wizard_pump_closed_loop_supported)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pump_bolus_only_supported)).assertDoesNotExist()
    }

    @Test
    fun `a pump with bolus but no closed loop shows bolus only`() {
        apiVersion = TandemPumpApiVersion.VERSION_3_0
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.tandem_wizard_pump_bolus_only_supported)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pump_closed_loop_supported)).assertDoesNotExist()
    }

    @Test
    fun `an unknown pump version shows open loop only`() {
        compose.onNodeWithText(text(R.string.tandem_wizard_pump_open_loop_only)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pump_closed_loop_supported)).assertDoesNotExist()
    }

    @Test
    fun `finish closes the wizard`() {
        compose.onNodeWithText(text(R.string.tandem_wizard_finish)).performClick()

        assertThat(finishCount).isEqualTo(1)
    }
}
