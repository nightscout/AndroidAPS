package app.aaps.pump.omnipod.common.ui.wizard.compose.steps

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource

/**
 * Shared info step composable used by all info-only wizard steps
 * (StartActivation, PodActivated, StartDeactivation, PodDeactivated, PodDiscarded).
 */
@Composable
fun InfoStep(
    text: TextRef,
    isFinishStep: Boolean,
    onNext: () -> Unit,
    onCancel: (() -> Unit)?
) {
    InfoStepContent(
        text = stringResource(text),
        isFinishStep = isFinishStep,
        onNext = onNext,
        onCancel = onCancel
    )
}

/**
 * @see PreviewInfoStep
 * @see PreviewInfoStepFinish
 */
@Composable
internal fun InfoStepContent(
    text: String,
    isFinishStep: Boolean,
    onNext: () -> Unit,
    onCancel: (() -> Unit)?
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = if (isFinishStep) stringResource(CoreUiStrings.finish)
            else stringResource(CoreUiStrings.next),
            onClick = onNext
        ),
        secondaryButton = if (onCancel != null) WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        ) else null
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
