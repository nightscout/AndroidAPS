package app.aaps.core.ui.compose.dialogs

import android.content.Context
import androidx.compose.material3.MaterialTheme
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

    private fun show(onConfirm: (String, String) -> Unit = { _, _ -> }, onCancel: () -> Unit = {}) {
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
    fun enteringBothFields_confirmsBothValues() {
        var first: String? = null
        var second: String? = null
        show(onConfirm = { a, b -> first = a; second = b })

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("alpha")
        fields[1].performTextInput("beta")
        compose.onNodeWithText(okLabel).performClick()

        assertThat(first).isEqualTo("alpha")
        assertThat(second).isEqualTo("beta")
    }

    @Test
    fun keyboardKeys_goToTheSecondFieldAndThenConfirm() {
        var confirmed: Pair<String, String>? = null
        show(onConfirm = { a, b -> confirmed = a to b })
        val fields = compose.onAllNodes(hasSetTextAction())

        fields[0].assertIsFocused()
        fields[0].performTextInput("alpha")
        fields[0].performImeAction()
        fields[1].assertIsFocused()
        assertThat(confirmed).isNull()

        fields[1].performTextInput("beta")
        fields[1].performImeAction()
        assertThat(confirmed).isEqualTo("alpha" to "beta")
    }

    @Test
    fun cancel_firesOnCancel() {
        var cancels = 0
        show(onCancel = { cancels++ })

        compose.onNodeWithText(cancelLabel).performClick()

        assertThat(cancels).isEqualTo(1)
    }
}
