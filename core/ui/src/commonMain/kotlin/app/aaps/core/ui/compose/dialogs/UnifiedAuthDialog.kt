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
import app.aaps.core.interfaces.protection.AuthMethod
import app.aaps.core.interfaces.protection.AuthorizationResult
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.protection.ProtectionType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.stringResource

/**
 * Unified authentication dialog that accepts a single credential input and tries it
 * against all configured authentication methods (from highest level down).
 *
 * Returns the highest matching [ProtectionCheck.Protection] level.
 * Shows numeric keyboard only if all methods use PIN input.
 *
 * @param methods Available authentication methods (excluding biometric, which is handled separately)
 * @param checkPassword Function to verify an entered password against a stored hash
 * @param onResult Callback with the authorization result
 */
@Composable
fun UnifiedAuthDialog(
    methods: List<AuthMethod>,
    checkPassword: (password: String, hash: String) -> Boolean,
    onResult: (AuthorizationResult) -> Unit
) {
    // Use numeric keyboard only if ALL methods are PIN-based
    val pinInput = methods.isNotEmpty() && methods.all { it.isPinInput }
    val hasPin = methods.any { it.isPinInput }
    val hasCustomPassword = methods.any { it.type == ProtectionType.CUSTOM_PASSWORD }

    // Pick hint: master password is always accepted, plus any custom credentials
    val hintRes = when {
        hasPin -> CoreUiStrings.auth_hint_master_or_pin
        hasCustomPassword -> CoreUiStrings.auth_hint_master_or_password
        else -> CoreUiStrings.auth_hint_master_password
    }

    val password = remember { TextFieldState() }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun tryAuthenticate() {
        keyboardController?.hide()
        val entered = password.text.toString()
        // Try from highest level down to find the best match
        val sorted = methods
            .filter { it.type != ProtectionType.BIOMETRIC && it.credentialHash.isNotEmpty() }
            .sortedByDescending { it.level.level }

        for (method in sorted) {
            if (checkPassword(entered, method.credentialHash)) {
                onResult(AuthorizationResult(method.level, ProtectionResult.GRANTED))
                return
            }
        }
        onResult(AuthorizationResult(null, ProtectionResult.DENIED))
    }

    AlertDialog(
        onDismissRequest = { onResult(AuthorizationResult(null, ProtectionResult.CANCELLED)) },
        icon = {
            Icon(
                imageVector = Icons.Filled.Key,
                contentDescription = null
            )
        },
        title = {
            Text(
                text = stringResource(CoreUiStrings.biometric_title),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        },
        text = {
            PasswordTextField(
                state = password,
                label = stringResource(hintRes),
                modifier = Modifier.focusRequester(focusRequester),
                pinInput = pinInput,
                onDone = { if (password.text.isNotBlank()) tryAuthenticate() }
            )
        },
        confirmButton = {
            TextButton(
                enabled = password.text.isNotBlank(),
                onClick = { tryAuthenticate() }
            ) {
                Text(stringResource(CoreUiStrings.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = { onResult(AuthorizationResult(null, ProtectionResult.CANCELLED)) }) {
                Text(stringResource(CoreUiStrings.cancel))
            }
        },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    )
}
