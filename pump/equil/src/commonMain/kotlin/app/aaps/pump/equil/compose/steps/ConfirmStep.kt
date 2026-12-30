package app.aaps.pump.equil.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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

@Composable
internal fun ConfirmStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val hasBack = viewModel.hasPreviousStep(EquilWizardStep.CONFIRM)

    ConfirmStepContent(
        isLoading = isLoading,
        errorMessage = errorMessage,
        onFinish = { viewModel.startConfirm() },
        onBack = if (hasBack) ({ viewModel.moveToPreviousStep(EquilWizardStep.CONFIRM) }) else null,
        onCancel = onCancel
    )
}

/**
 * @see ConfirmStepPreview
 * @see ConfirmStepLoadingPreview
 * @see ConfirmStepErrorPreview
 */
@Composable
internal fun ConfirmStepContent(
    isLoading: Boolean,
    errorMessage: String?,
    onFinish: () -> Unit,
    onBack: (() -> Unit)?,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.finish),
            onClick = onFinish,
            loading = isLoading
        ),
        secondaryButton = if (!isLoading) WizardButton(
            text = stringResource(if (onBack != null) CoreUiStrings.back else CoreUiStrings.cancel),
            onClick = onBack ?: onCancel
        ) else null
    ) {
        Text(
            text = stringResource(EquilStrings.equil_install),
            style = MaterialTheme.typography.titleMedium
        )

        if (errorMessage != null) {
            Spacer(Modifier.height(AapsSpacing.medium))
            ErrorBanner(message = errorMessage)
        }
    }
}
