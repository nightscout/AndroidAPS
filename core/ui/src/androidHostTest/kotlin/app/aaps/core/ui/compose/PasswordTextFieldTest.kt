package app.aaps.core.ui.compose

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PasswordTextFieldTest {

    @get:Rule
    val compose = createComposeRule()

    private val state = TextFieldState()

    /** What an accessibility service, such as a screen reader, can read from the field. */
    private fun reported() = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    private fun drawn(): String {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertThat(read(layouts)).isTrue() }
        return layouts.single().layoutInput.text.text
    }

    @Test
    fun everyCharacterIsHiddenOnTheScreenAndForAccessibilityServices() {
        compose.setContent { MaterialTheme { PasswordTextField(state = state, label = "Password") } }

        compose.onNode(hasSetTextAction()).performTextInput("a")
        assertThat(drawn()).isEqualTo("\u2022")
        assertThat(reported()).isEqualTo("\u2022")
        compose.onNode(hasSetTextAction()).performTextInput("bc")
        assertThat(drawn()).isEqualTo("\u2022\u2022\u2022")
        assertThat(reported()).isEqualTo("\u2022\u2022\u2022")

        assertThat(state.text.toString()).isEqualTo("abc")
    }

    @Test
    fun anErrorIsShownBelowTheField() {
        compose.setContent { MaterialTheme { PasswordTextField(state = state, label = "Password", errorText = "Wrong password") } }

        compose.onNodeWithText("Wrong password").assertIsDisplayed()
    }
}
