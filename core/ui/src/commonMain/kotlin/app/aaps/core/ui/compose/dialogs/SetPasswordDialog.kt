package app.aaps.core.ui.compose.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.stringResource

/**
 * Dialog for setting a new password or PIN.
 * The password is entered twice. When the two differ, the dialog stays open and says so below the second field.
 *
 * @param title Dialog title
 * @param pinInput If true, shows numeric keyboard for PIN input
 * @param onConfirm Called with the password when OK is clicked and both entries are the same; empty means "clear it"
 * @param onCancel Called when Cancel is clicked or dialog is dismissed
 *
 * @see SetPasswordDialogPreview
 */
@Composable
fun SetPasswordDialog(
    title: String,
    pinInput: Boolean,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit
) {
    val password1 = remember { TextFieldState() }
    val password2 = remember { TextFieldState() }
    var mismatch by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun confirm() {
        val password = password1.text.toString()
        mismatch = password != password2.text.toString()
        if (!mismatch) onConfirm(password)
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
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PasswordTextField(
                    state = password1,
                    label = stringResource(if (pinInput) CoreUiStrings.protection_pin_hint else CoreUiStrings.protection_password_hint),
                    modifier = Modifier.focusRequester(focusRequester),
                    pinInput = pinInput,
                    imeAction = ImeAction.Next
                )

                PasswordTextField(
                    state = password2,
                    label = stringResource(if (pinInput) CoreUiStrings.confirm_pin_hint else CoreUiStrings.confirm_password_hint),
                    pinInput = pinInput,
                    errorText = if (mismatch) stringResource(if (pinInput) CoreUiStrings.pin_dont_match else CoreUiStrings.passwords_dont_match) else null,
                    onDone = { confirm() }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { confirm() }) {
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
