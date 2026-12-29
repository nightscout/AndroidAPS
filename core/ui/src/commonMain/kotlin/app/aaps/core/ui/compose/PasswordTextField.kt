package app.aaps.core.ui.compose

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType

/** What stands for a character of a password, on the screen and for accessibility services. */
private const val HIDDEN_CHARACTER = '\u2022'

/**
 * A field for a password or a PIN. Every character is hidden at once, also the one typed last.
 *
 * Use this one, not Material's [OutlinedSecureTextField]: that field hides the text on the screen only and tells the
 * real password to every accessibility service.
 *
 * Keep [state] in a plain `remember { TextFieldState() }` for a password that protects AAPS: `rememberTextFieldState()`
 * also writes the text into the saved state of the activity.
 *
 * @param pinInput shows the number keyboard
 * @param errorText marks the field as wrong and says why below it; null while the text is fine
 * @param onDone called for the action key of the keyboard; null leaves that key to the system
 */
@Composable
fun PasswordTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    pinInput: Boolean = false,
    enabled: Boolean = true,
    errorText: String? = null,
    imeAction: ImeAction = ImeAction.Done,
    onDone: (() -> Unit)? = null,
    inputTransformation: InputTransformation? = null
) {
    OutlinedSecureTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .semantics { editableText = AnnotatedString(HIDDEN_CHARACTER.toString().repeat(state.text.length)) },
        enabled = enabled,
        label = { Text(label) },
        supportingText = errorText?.let { { Text(it) } },
        isError = errorText != null,
        inputTransformation = inputTransformation,
        textObfuscationMode = TextObfuscationMode.Hidden,
        textObfuscationCharacter = HIDDEN_CHARACTER,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = if (pinInput) KeyboardType.NumberPassword else KeyboardType.Password,
            imeAction = imeAction
        ),
        onKeyboardAction = onDone?.let { KeyboardActionHandler { _ -> it() } }
    )
}
