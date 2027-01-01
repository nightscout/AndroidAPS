package app.aaps.pump.medtrum.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import app.aaps.pump.medtrum.extension.label

@Composable
fun ActivateStep(
    viewModel: MedtrumPatchViewModel,
    onCancel: () -> Unit
) {
    val patchStep by viewModel.patchStep.collectAsStateWithLifecycle()
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val pumpState by viewModel.medtrumPump.pumpStateFlow.collectAsStateWithLifecycle()

    val isActivating = patchStep == PatchStep.ACTIVATE
    val isComplete = patchStep == PatchStep.ACTIVATE_COMPLETE

    var error by remember { mutableStateOf<MedtrumPatchViewModel.WizardError?>(null) }

    // Trigger activation when entering ACTIVATE step
    // Note: use Unit as key to only trigger once when entering the step, not on every patchStep change
    // To avoid sending repeated commands and triggering errors and other unintended consequences
    LaunchedEffect(Unit) {
        if (patchStep == PatchStep.ACTIVATE) {
            viewModel.startActivate()
        }
    }

    // Auto-navigate on activated and handle unexpected states
    LaunchedEffect(setupStep) {
        if (!isActivating) return@LaunchedEffect
        when (setupStep) {
            MedtrumPatchViewModel.SetupStep.ACTIVATED -> viewModel.moveStep(PatchStep.ACTIVATE_COMPLETE)

            MedtrumPatchViewModel.SetupStep.INITIAL,
            MedtrumPatchViewModel.SetupStep.PRIMED    -> Unit

            else                                      -> error = viewModel.errorFor(setupStep)
        }
    }

    val state = when {
        isActivating -> ActivateState.ACTIVATING
        isComplete   -> ActivateState.COMPLETE
        else         -> ActivateState.ACTIVATING
    }

    ActivateStepContent(
        state = state,
        reservoirLevel = viewModel.medtrumPump.reservoir ?: 0.0,
        stoppedReason = if (pumpState.isSuspendedByPump()) stringResource(pumpState.label) else null,
        onComplete = { viewModel.moveToPostActivationStep() },
        onCancel = onCancel
    )

    error?.let {
        WizardErrorDialog(it) {
            error = null
            viewModel.moveStep(PatchStep.CANCEL)
        }
    }
}

internal enum class ActivateState { ACTIVATING, COMPLETE }

/**
 * @see PreviewActivating
 * @see ActivateStepPreviewComplete
 */
@Composable
internal fun ActivateStepContent(
    state: ActivateState,
    reservoirLevel: Double = 0.0,
    stoppedReason: String? = null,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = when (state) {
            ActivateState.ACTIVATING -> null
            ActivateState.COMPLETE   -> WizardButton(text = stringResource(CoreUiStrings.ok), onClick = onComplete)
        },
        secondaryButton = if (state != ActivateState.COMPLETE) WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        ) else null
    ) {
        when (state) {
            ActivateState.ACTIVATING -> {
                Text(
                    text = stringResource(MedtrumStrings.activating_pump),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(48.dp))
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(64.dp)
                        .align(Alignment.CenterHorizontally)
                )
            }

            ActivateState.COMPLETE   -> {
                Text(
                    text = stringResource(MedtrumStrings.activating_complete, reservoirLevel),
                    style = MaterialTheme.typography.bodyLarge
                )
                // The patch stopped delivery by itself: tell the user what to do
                stoppedReason?.let { reason ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(MedtrumStrings.activated_but_suspended, reason, stringResource(MedtrumStrings.reset_alarms_label)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(MedtrumStrings.can_export_settings),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(MedtrumStrings.press_OK_to_return).stripHtml(),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
