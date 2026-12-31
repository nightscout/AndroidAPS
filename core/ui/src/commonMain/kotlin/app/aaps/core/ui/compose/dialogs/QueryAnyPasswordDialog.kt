package app.aaps.core.ui.compose.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.stringResource

/**
 * Dialog for querying a free-form password with optional explanation and warning messages.
 * Does NOT validate the password - just returns whatever was entered.
 *
 * @param title Dialog title
 * @param passwordExplanation Optional explanation text shown above the input
 * @param passwordWarning Optional warning text shown in error color
 * @param onConfirm Called with entered password when OK is clicked
 * @param onCancel Called when Cancel is clicked or dialog is dismissed
 *
 * @see QueryAnyPasswordDialogPreview
 */
@Composable
fun QueryAnyPasswordDialog(
    title: String,
    passwordExplanation: String? = null,
    passwordWarning: String? = null,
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
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                passwordExplanation?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                passwordWarning?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (passwordExplanation != null || passwordWarning != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                }

                PasswordTextField(
                    state = password,
                    label = stringResource(CoreUiStrings.protection_password_hint),
                    modifier = Modifier.focusRequester(focusRequester),
                    errorText = errorMessage,
                    onDone = { if (password.text.isNotBlank()) confirm() }
                )
            }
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
