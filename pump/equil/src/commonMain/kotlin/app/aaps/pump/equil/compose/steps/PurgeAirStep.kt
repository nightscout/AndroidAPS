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
import app.aaps.pump.equil.compose.EquilWizardStep
import app.aaps.pump.equil.compose.EquilWizardViewModel

/** A reservoir or battery change with the old infusion set: the needle of the pump is filled before it goes on the base. */
@Composable
internal fun PurgeAirStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    PurgeAirStepContent(
        isLoading = isLoading,
        errorMessage = errorMessage,
        onPurgeAir = { viewModel.startAirRemoval() },
        onNext = { viewModel.moveToNextStep(EquilWizardStep.PURGE_AIR) },
        onCancel = onCancel
    )
}

/**
 * Next does not wait for a purge: when there is a drop on the needle after the fill, nothing is left to do.
 *
 * @see PurgeAirStepPreview
 * @see PurgeAirStepLoadingPreview
 * @see PurgeAirStepErrorPreview
 */
@Composable
internal fun PurgeAirStepContent(
    isLoading: Boolean,
    errorMessage: String?,
    onPurgeAir: () -> Unit,
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNext,
            loading = isLoading,
            enabled = !isLoading
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(EquilStrings.equil_insert),
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = stringResource(EquilStrings.equil_insert2),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )

        Spacer(Modifier.height(AapsSpacing.medium))

        Button(
            onClick = onPurgeAir,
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
