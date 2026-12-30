package app.aaps.core.ui.compose.dialogs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.stringResource

/**
 * Dialog for querying an existing password or PIN.
 *
 * @param title Dialog title
 * @param pinInput If true, shows numeric keyboard for PIN input
 * @param errorMessage Shown below the field, for example after a wrong password. The keyboard can cover a message at the
 * bottom of the screen: on iOS it stays open here.
 * @param onConfirm Called with entered password when OK is clicked or Done is pressed
 * @param onCancel Called when Cancel is clicked or dialog is dismissed
 *
 * @see QueryPasswordDialogPreview
 */
@Composable
fun QueryPasswordDialog(
    title: String,
    pinInput: Boolean,
    errorMessage: String? = null,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit
) {
    val password = remember { TextFieldState() }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun confirm() {
        keyboardController?.hide()
        onConfirm(password.text.toString())
    }

    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                imageVector = Icons.Filled.Key,
                contentDescription = null
            )
        },
        title = {
            Text(
                text = title,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        },
        text = {
            PasswordTextField(
                state = password,
                label = stringResource(if (pinInput) CoreUiStrings.protection_pin_hint else CoreUiStrings.protection_password_hint),
                modifier = Modifier.focusRequester(focusRequester),
                pinInput = pinInput,
                errorText = errorMessage,
                onDone = { if (password.text.isNotBlank()) confirm() }
            )
        },
        confirmButton = {
            TextButton(
                enabled = password.text.isNotBlank(),
                onClick = { confirm() }
            ) {
                Text(stringResource(CoreUiStrings.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(CoreUiStrings.cancel))
            }
        },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    )
}
