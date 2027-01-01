package app.aaps.pump.medtrum.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel

@Composable
fun AttachStep(
    viewModel: MedtrumPatchViewModel,
    onCancel: () -> Unit
) {
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val stepWaitingForLink by viewModel.stepWaitingForLink.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<MedtrumPatchViewModel.WizardError?>(null) }

    LaunchedEffect(setupStep) {
        if (setupStep != MedtrumPatchViewModel.SetupStep.PRIMED && setupStep != MedtrumPatchViewModel.SetupStep.INITIAL) {
            error = viewModel.errorFor(setupStep)
        }
    }

    AttachStepContent(
        waitsForLink = stepWaitingForLink != null,
        onNext = { viewModel.moveStep(PatchStep.ACTIVATE) },
        onCancel = onCancel
    )

    error?.let {
        WizardErrorDialog(it) {
            error = null
            viewModel.moveStep(PatchStep.CANCEL)
        }
    }
}

/**
 * @see PreviewAttachStep
 */
@Composable
internal fun AttachStepContent(
    waitsForLink: Boolean = false,
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNext,
            loading = waitsForLink
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(MedtrumStrings.remove_safety_lock),
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(MedtrumStrings.press_next_to_start_activation).stripHtml(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
