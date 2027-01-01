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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel

@Composable
fun PrepareStep(
    viewModel: MedtrumPatchViewModel,
    onCancel: () -> Unit
) {
    val patchStep by viewModel.patchStep.collectAsStateWithLifecycle()
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val reservoirLevel by viewModel.medtrumPump.reservoirFlow.collectAsStateWithLifecycle()

    val stepWaitingForLink by viewModel.stepWaitingForLink.collectAsStateWithLifecycle()

    val isConnecting = patchStep == PatchStep.PREPARE_PATCH_CONNECT
    val isFilled = setupStep == MedtrumPatchViewModel.SetupStep.FILLED
    val isError = setupStep == MedtrumPatchViewModel.SetupStep.ERROR

    var error by remember { mutableStateOf<MedtrumPatchViewModel.WizardError?>(null) }

    LaunchedEffect(Unit) {
        if (patchStep == PatchStep.PREPARE_PATCH_CONNECT) {
            viewModel.preparePatchConnect()
        } else {
            viewModel.preparePatch()
            viewModel.loadInsulins()
        }
    }

    // During connect phase, unexpected states (including ERROR) trigger OkDialog + cancel
    LaunchedEffect(setupStep) {
        if (!isConnecting) return@LaunchedEffect

        when (setupStep) {
            MedtrumPatchViewModel.SetupStep.INITIAL,
            MedtrumPatchViewModel.SetupStep.FILLED,
            MedtrumPatchViewModel.SetupStep.STOPPED -> Unit

            else                                    -> error = viewModel.errorFor(setupStep)
        }
    }

    val state = when {
        patchStep == PatchStep.PREPARE_PATCH -> PrepareState.INITIAL
        isFilled                             -> PrepareState.FILLED
        isConnecting                         -> PrepareState.CONNECTING
        isError                              -> PrepareState.ERROR
        else                                 -> PrepareState.INITIAL
    }

    PrepareStepContent(
        state = state,
        reservoirLevel = reservoirLevel ?: 0.0,
        pumpState = viewModel.medtrumPump.pumpState.toString(),
        waitsForLink = stepWaitingForLink != null,
        onNext = {
            viewModel.moveStep(PatchStep.PREPARE_PATCH_CONNECT)
        },
        onFilled = {
            if (viewModel.showInsulinStep) viewModel.moveStep(PatchStep.SELECT_INSULIN)
            else viewModel.moveStep(PatchStep.PRIME)
        },
        onRetry = {
            viewModel.updateSetupStep(MedtrumPatchViewModel.SetupStep.INITIAL)
            viewModel.moveStep(PatchStep.PREPARE_PATCH_CONNECT)
        },
        onCancel = onCancel
    )

    error?.let {
        WizardErrorDialog(it) {
            error = null
            viewModel.moveStep(PatchStep.CANCEL)
        }
    }
}

internal enum class PrepareState { INITIAL, CONNECTING, FILLED, ERROR }

/**
 * @see PreviewInitial
 * @see PreviewFilled
 * @see PreviewError
 */
@Composable
internal fun PrepareStepContent(
    state: PrepareState,
    reservoirLevel: Double = 0.0,
    pumpState: String = "",
    waitsForLink: Boolean = false,
    onNext: () -> Unit,
    onFilled: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = when (state) {
            PrepareState.INITIAL -> WizardButton(text = stringResource(CoreUiStrings.next), onClick = onNext, loading = waitsForLink)
            PrepareState.CONNECTING -> null
            PrepareState.FILLED -> WizardButton(text = stringResource(CoreUiStrings.next), onClick = onFilled, loading = waitsForLink)
            PrepareState.ERROR -> WizardButton(text = stringResource(CoreUiStrings.retry), onClick = onRetry)
        },
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        when (state) {
            PrepareState.INITIAL -> {
                Text(
                    text = stringResource(MedtrumStrings.patch_begin_activation).stripHtml(),
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            PrepareState.CONNECTING,
            PrepareState.FILLED,
            PrepareState.ERROR   -> {
                Text(
                    text = stringResource(MedtrumStrings.connect_pump_base).stripHtml(),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(MedtrumStrings.note_min_70_units),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (reservoirLevel > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(MedtrumStrings.reservoir_text_and_level, reservoirLevel),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(MedtrumStrings.do_not_attach_to_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                if (state == PrepareState.ERROR) {
                    Spacer(Modifier.height(8.dp))
                    ErrorBanner(message = stringResource(MedtrumStrings.unexpected_state, pumpState))
                }
                if (state == PrepareState.CONNECTING) {
                    Spacer(Modifier.height(48.dp))
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(64.dp)
                            .align(Alignment.CenterHorizontally)
                    )
                }
            }
        }
    }
}
