package app.aaps.pump.equil.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.compose.EquilWizardViewModel

@Composable
internal fun AirStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    AirStepContent(
        isLoading = isLoading,
        errorMessage = errorMessage,
        onRemoveAir = { viewModel.startAirRemoval() },
        onFinish = { viewModel.finishAirStep() },
        onCancel = onCancel
    )
}

/**
 * @see AirStepPreview
 * @see AirStepErrorPreview
 */
@Composable
internal fun AirStepContent(
    isLoading: Boolean,
    errorMessage: String?,
    onRemoveAir: () -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onFinish,
            loading = isLoading,
            // The purge is optional, as the text says and as before the Compose screens: on an infusion set that is
            // already filled (the pump paired again on the same set) it would push its insulin into the body.
            enabled = !isLoading
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(EquilStrings.equil_hint2),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = stringResource(EquilStrings.equil_hint1),
            style = MaterialTheme.typography.bodyLarge
        )

        Spacer(Modifier.height(AapsSpacing.medium))

        Button(
            onClick = onRemoveAir,
            enabled = !isLoading
        ) {
            Text(stringResource(EquilStrings.equil_air))
        }

        if (errorMessage != null) {
            Spacer(Modifier.height(AapsSpacing.medium))
            ErrorBanner(message = errorMessage)
        }
    }
}
