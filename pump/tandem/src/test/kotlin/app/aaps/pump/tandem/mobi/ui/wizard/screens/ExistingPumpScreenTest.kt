package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.pump.tandem.R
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
 * Compose UI test for [ExistingPumpScreen], run on the JVM with Robolectric (no emulator).
 *
 * The screen gets the data of the paired pump as parameters. The test records whether the user
 * continues (remove the pump and pair a new one) or cancels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ExistingPumpScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val actions = mutableListOf<String>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        compose.setContent {
            MaterialTheme {
                ExistingPumpScreen(
                    pumpName = "Mobi 1234",
                    pumpSerial = "90001234",
                    pumpAddress = "11:22:33:44:55:66",
                    onContinue = { actions.add("continue") },
                    onCancel = { actions.add("cancel") }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `the name, serial and address of the paired pump are shown`() {
        compose.onNodeWithText("Mobi 1234").assertIsDisplayed()
        compose.onNodeWithText("90001234").assertIsDisplayed()
        compose.onNodeWithText("11:22:33:44:55:66").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_message)).assertIsDisplayed()
    }

    @Test
    fun `continue asks to remove the pump`() {
        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_continue)).performClick()

        assertThat(actions).containsExactly("continue")
    }

    @Test
    fun `cancel keeps the pump`() {
        compose.onNodeWithText(text(R.string.tandem_wizard_existing_pump_cancel)).performClick()

        assertThat(actions).containsExactly("cancel")
    }
}
