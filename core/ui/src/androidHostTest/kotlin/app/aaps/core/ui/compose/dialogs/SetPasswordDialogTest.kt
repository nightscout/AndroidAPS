package app.aaps.core.ui.compose.dialogs

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import app.aaps.core.ui.R
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SetPasswordDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var okLabel: String
    private lateinit var cancelLabel: String

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        okLabel = context.getString(R.string.ok)
        cancelLabel = context.getString(R.string.cancel)
    }

    private fun show(onConfirm: (String) -> Unit = {}, onCancel: () -> Unit = {}) {
        compose.setContent {
            MaterialTheme {
                SetPasswordDialog(
                    title = "Set New Password",
                    pinInput = false,
                    onConfirm = onConfirm,
                    onCancel = onCancel
                )
            }
        }
    }

    @Test
    fun theFirstFieldHasTheCursor_whenTheDialogOpens() {
        show()
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()
    }

    @Test
    fun theSamePasswordTwice_isConfirmed() {
        var confirmed: String? = null
        show(onConfirm = { confirmed = it })

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("alpha")
        fields[1].performTextInput("alpha")
        compose.onNodeWithText(okLabel).performClick()

        assertThat(confirmed).isEqualTo("alpha")
    }

    /** A message at the bottom of the screen can be behind the keyboard, so the dialog says it itself. */
    @Test
    fun twoDifferentPasswords_areNotConfirmed_andTheDialogSaysWhy() {
        val dontMatch = RuntimeEnvironment.getApplication().getString(R.string.passwords_dont_match)
        var confirmed: String? = null
        show(onConfirm = { confirmed = it })
        compose.onNodeWithText(dontMatch).assertDoesNotExist()

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("alpha")
        fields[1].performTextInput("alph")
        compose.onNodeWithText(okLabel).performClick()
        compose.onNodeWithText(dontMatch).assertIsDisplayed()
        assertThat(confirmed).isNull()

        fields[1].performTextInput("a")
        compose.onNodeWithText(okLabel).performClick()
        assertThat(confirmed).isEqualTo("alpha")
    }

    /** Both fields empty means "clear the password", and the caller decides what that does. */
    @Test
    fun twoEmptyFields_areConfirmed() {
        var confirmed: String? = null
        show(onConfirm = { confirmed = it })

        compose.onNodeWithText(okLabel).performClick()

        assertThat(confirmed).isEmpty()
    }

    @Test
    fun keyboardKeys_goToTheSecondFieldAndThenConfirm() {
        var confirmed: String? = null
        show(onConfirm = { confirmed = it })
        val fields = compose.onAllNodes(hasSetTextAction())

        fields[0].assertIsFocused()
        fields[0].performTextInput("alpha")
        fields[0].performImeAction()
        fields[1].assertIsFocused()
        assertThat(confirmed).isNull()

        fields[1].performTextInput("alpha")
        fields[1].performImeAction()
        assertThat(confirmed).isEqualTo("alpha")
    }

    @Test
    fun cancel_firesOnCancel() {
        var cancels = 0
        show(onCancel = { cancels++ })

        compose.onNodeWithText(cancelLabel).performClick()

        assertThat(cancels).isEqualTo(1)
    }
}
