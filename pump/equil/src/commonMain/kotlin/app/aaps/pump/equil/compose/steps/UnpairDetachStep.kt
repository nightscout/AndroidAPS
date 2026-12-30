package app.aaps.pump.equil.compose.steps

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.compose.EquilUiConstants
import app.aaps.pump.equil.compose.EquilWizardViewModel

@Composable
internal fun UnpairDetachStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    UnpairDetachStepContent(
        isLoading = isLoading,
        errorMessage = errorMessage,
        animation = EquilAnimation.DETACH,
        onNext = { viewModel.startUnpairDetach() },
        onCancel = onCancel
    )
}

/**
 * @see UnpairDetachStepPreview
 * @see UnpairDetachStepLoadingPreview
 * @see UnpairDetachStepErrorPreview
 */
@Composable
internal fun UnpairDetachStepContent(
    isLoading: Boolean,
    errorMessage: String?,
    animation: EquilAnimation,
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNext,
            loading = isLoading
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(EquilStrings.equil_change_content),
            style = MaterialTheme.typography.bodyLarge
        )
        EquilAnimationImage(
            animation = animation,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = EquilUiConstants.ANIMATION_MAX_HEIGHT)
        )
        Text(
            text = stringResource(EquilStrings.equil_hint_dressing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        if (errorMessage != null) {
            ErrorBanner(message = errorMessage)
        }
    }
}
