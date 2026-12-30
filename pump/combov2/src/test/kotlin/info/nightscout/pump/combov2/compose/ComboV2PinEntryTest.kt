package info.nightscout.pump.combov2.compose

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import app.aaps.core.ui.R as CoreUiR

/** The field for the PIN that the Combo shows while it pairs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComboV2PinEntryTest {

    @get:Rule
    val compose = createComposeRule()

    private val pinField = TextFieldState()
    private var submits = 0
    private val ok: String get() = (RuntimeEnvironment.getApplication() as Context).getString(CoreUiR.string.ok)

    private fun show() = compose.setContent {
        MaterialTheme {
            InProgressSection(
                state = ComboV2PairWizardUiState(phase = PairWizardPhase.InProgress, pinEntryVisible = true),
                pinField = pinField,
                onSubmitPin = { submits++; true },
                onRequestCancel = {}
            )
        }
    }

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)

    @Test
    fun theDigitsAreShownInGroupsAsOnThePump() {
        show()

        type("123")
        compose.onNode(hasSetTextAction()).assertTextContains("123")
        type("4567")
        compose.onNode(hasSetTextAction()).assertTextContains("123 456 7")
        type("890")
        compose.onNode(hasSetTextAction()).assertTextContains("123 456 7890")

        assertThat(pinField.text.toString()).isEqualTo("1234567890")
    }

    @Test
    fun onlyTheTenDigitsOfThePinAreKept() {
        show()

        type("1a2 b3-4c5")
        assertThat(pinField.text.toString()).isEqualTo("12345")
        type("67890123")
        assertThat(pinField.text.toString()).isEqualTo("1234567890")
    }

    @Test
    fun okNeedsTheWholePin() {
        show()

        type("123456789")
        compose.onNodeWithText(ok).assertIsNotEnabled()
        type("0")
        compose.onNodeWithText(ok).assertIsEnabled()
        compose.onNodeWithText(ok).performClick()

        assertThat(submits).isEqualTo(1)
    }
}
