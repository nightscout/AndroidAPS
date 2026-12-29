package app.aaps.pump.equil.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.pump.equil.R
import app.aaps.pump.equil.compose.EquilWizardViewModel
import app.aaps.core.ui.R as CoreUiR

private val HEX_4_PATTERN = Regex("^[A-F0-9]{4}$")

/** The password in capital letters, cut to its 4 characters. */
private val Hex4Input = InputTransformation {
    val typed = asCharSequence().toString()
    val wanted = typed.uppercase().take(4)
    if (wanted != typed) replace(0, length, wanted)
}

/**
 * Password entry step for Equil pairing.
 * Shown after the user selects a device from the BLE scan step.
 */
@Composable
internal fun PasswordStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val scanning by viewModel.scanning.collectAsStateWithLifecycle()
    val scanError by viewModel.scanError.collectAsStateWithLifecycle()
    val selectedDeviceName by viewModel.selectedDeviceName.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current

    val passwordField = rememberTextFieldState()
    val password = passwordField.text.toString()
    val passwordErrorText = stringResource(app.aaps.core.ui.R.string.error_mustbe4hexadidits)
    val isPasswordValid = password.isEmpty() || HEX_4_PATTERN.matches(password)

    WizardStepLayout(
        modifier = Modifier.clearFocusOnTap(focusManager),
        secondaryButton = WizardButton(
            text = stringResource(app.aaps.core.ui.R.string.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(R.string.equil_pair_password_title, selectedDeviceName),
            style = MaterialTheme.typography.titleMedium
        )

        PasswordTextField(
            state = passwordField,
            label = stringResource(R.string.equil_set_pair_password),
            errorText = if (isPasswordValid) null else passwordErrorText,
            inputTransformation = Hex4Input
        )

        Text(
            text = stringResource(R.string.equil_password_tips),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(AapsSpacing.medium))

        val pairLabel = stringResource(R.string.equil_pair)
        val busyLabel = stringResource(CoreUiR.string.please_wait)
        Button(
            onClick = {
                if (isPasswordValid) {
                    viewModel.startPairing(password)
                }
            },
            enabled = !scanning && isPasswordValid,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                // Only a spinner is drawn while scanning; keep the name and say it is busy.
                .then(
                    if (scanning) Modifier.semantics {
                        contentDescription = pairLabel
                        stateDescription = busyLabel
                    }
                    else Modifier
                )
        ) {
            if (scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Text(
                    text = if (scanError != null) stringResource(app.aaps.core.ui.R.string.retry)
                    else stringResource(R.string.equil_pair)
                )
            }
        }

        scanError?.let { error ->
            ErrorBanner(message = error)
        }
    }
}
