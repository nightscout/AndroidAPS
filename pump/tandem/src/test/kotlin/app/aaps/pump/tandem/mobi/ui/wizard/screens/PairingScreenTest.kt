package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aaps.pump.tandem.R
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [PairingScreen], run on the JVM with Robolectric (no emulator).
 *
 * The test holds the pairing status and the label in Compose states. It changes them while the screen
 * is shown, as the view model does while the pump pairs, and checks the text that the screen shows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PairingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var status by mutableIntStateOf(-1)
    private var label by mutableStateOf("")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                PairingScreen(pairingStatus = status, pairingLabel = label)
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `the status text follows each step of the pairing`() {
        setContent()
        val steps = listOf(
            0 to R.string.tandem_wizard_pairing_starting,
            40 to R.string.tandem_wizard_pairing_waiting_code,
            50 to R.string.tandem_wizard_pairing_connecting,
            70 to R.string.tandem_wizard_pairing_connected,
            80 to R.string.tandem_wizard_pairing_getting_info,
            90 to R.string.tandem_wizard_pairing_finalizing
        )

        for ((value, textId) in steps) {
            status = value
            compose.waitForIdle()
            compose.onNodeWithText(text(textId)).assertIsDisplayed()
        }
    }

    @Test
    fun `a status with no own text shows the in progress text`() {
        status = 63
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_in_progress)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_connecting)).assertDoesNotExist()
    }

    @Test
    fun `the progress label from the pump is shown and updated`() {
        label = "Sending code"
        setContent()
        compose.onNodeWithText("Sending code").assertIsDisplayed()

        label = "Reading pump info"
        compose.waitForIdle()

        compose.onNodeWithText("Reading pump info").assertIsDisplayed()
        compose.onNodeWithText("Sending code").assertDoesNotExist()
    }

    @Test
    fun `the screen shows a busy indicator while it pairs`() {
        setContent()

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_pairing_title)).assertIsDisplayed()
    }
}
