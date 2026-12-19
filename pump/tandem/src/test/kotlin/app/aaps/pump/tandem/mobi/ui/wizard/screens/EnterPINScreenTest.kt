package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
 * Compose UI test for [EnterPINScreen], run on the JVM with Robolectric (no emulator).
 *
 * The screen does not keep the PIN itself: it shows `enteredPIN` and reports each change. The test
 * acts as the view model. It records each reported change, keeps only the digits (max 6), as
 * `TandemMobiConnectionWizardViewModel.onPINChanged` does, and gives the result back to the screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class EnterPINScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var pin by mutableStateOf("")
    private val reported = mutableListOf<String>()
    private var nextCount = 0
    private var backCount = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                EnterPINScreen(
                    deviceName = "Tandem Mobi 123",
                    deviceAddress = "AA:BB:CC:DD:EE:FF",
                    enteredPIN = pin,
                    onPINChanged = { value ->
                        reported.add(value)
                        pin = value.filter { it.isDigit() }.take(6)
                    },
                    onNext = { nextCount++ },
                    onBack = { backCount++ }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun connectButton() = compose.onNode(hasText(text(R.string.tandem_wizard_connect)) and hasClickAction())

    private fun pinField() = compose.onNode(hasSetTextAction())

    @Test
    fun `the selected pump name and address are shown`() {
        setContent()

        compose.onNodeWithText(context.getString(R.string.tandem_wizard_selected_device, "Tandem Mobi 123", "AA:BB:CC:DD:EE:FF"))
            .assertIsDisplayed()
    }

    @Test
    fun `connect is disabled until six digits are entered`() {
        setContent()
        connectButton().assertIsNotEnabled()

        pinField().performTextInput("12345")
        connectButton().assertIsNotEnabled()

        pinField().performTextInput("6")
        connectButton().assertIsEnabled()
    }

    @Test
    fun `typed text is reported to the view model`() {
        setContent()

        pinField().performTextInput("4")

        assertThat(reported).containsExactly("4")
    }

    @Test
    fun `the digit counter follows the entered PIN`() {
        setContent()
        compose.onNodeWithText("0/6 digits").assertIsDisplayed()

        pinField().performTextInput("123")

        compose.onNodeWithText("3/6 digits").assertIsDisplayed()
    }

    @Test
    fun `letters that the view model removes do not count as digits`() {
        setContent()

        pinField().performTextInput("12ab")

        compose.onNodeWithText("2/6 digits").assertIsDisplayed()
        connectButton().assertIsNotEnabled()
    }

    @Test
    fun `connect with six digits goes on to the next step`() {
        pin = "123456"
        setContent()

        connectButton().performClick()

        assertThat(nextCount).isEqualTo(1)
        assertThat(backCount).isEqualTo(0)
    }

    @Test
    fun `a click on the disabled connect button does nothing`() {
        pin = "12"
        setContent()

        connectButton().performClick()

        assertThat(nextCount).isEqualTo(0)
    }

    @Test
    fun `back to scan goes back`() {
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_back_to_scan)).performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(nextCount).isEqualTo(0)
    }
}
