package app.aaps.core.ui.compose.dialogs

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.Test

/**
 * The input dialogs open with the cursor in their (first) field.
 *
 * It is tested on iOS too, because the content of a dialog is composed later there than on Android. A focus
 * request beside the dialog came before the field was there, and did nothing: the user had to tap the field first.
 *
 * The effects run at once here, as in the app. With the default dispatcher of the test they wait until the content of
 * the dialog is there, and the test passes with the fault too.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class DialogFocusTest {

    private val effectsAtOnce = ComposeUiTestConfig(effectContext = UnconfinedTestDispatcher())

    private fun opensWithTheCursorInTheFirstField(dialog: @Composable () -> Unit) = runComposeUiTest(effectsAtOnce) {
        setContent { MaterialTheme { dialog() } }
        onAllNodes(hasSetTextAction())[0].assertIsFocused()
    }

    @Test
    fun queryPassword() = opensWithTheCursorInTheFirstField {
        QueryPasswordDialog(title = "Title", pinInput = false, onConfirm = {}, onCancel = {})
    }

    @Test
    fun queryAnyPassword() = opensWithTheCursorInTheFirstField {
        QueryAnyPasswordDialog(title = "Title", passwordExplanation = "Explanation", onConfirm = {}, onCancel = {})
    }

    @Test
    fun setPassword() = opensWithTheCursorInTheFirstField {
        SetPasswordDialog(title = "Title", pinInput = false, onConfirm = {}, onCancel = {})
    }

    @Test
    fun unifiedAuth() = opensWithTheCursorInTheFirstField {
        UnifiedAuthDialog(methods = emptyList(), checkPassword = { _, _ -> false }, onResult = {})
    }

    @Test
    fun valueInput() = opensWithTheCursorInTheFirstField {
        ValueInputDialog(currentValue = 5.0, valueRange = 0.0..10.0, onValueConfirm = {}, onDismiss = {})
    }
}
