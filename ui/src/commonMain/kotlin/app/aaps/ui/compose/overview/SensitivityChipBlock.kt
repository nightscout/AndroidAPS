package app.aaps.ui.compose.overview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.chips.SensitivityChip
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.sensitivitySummary

/**
 * The sensitivity chip and its dialog. The chip is always shown, so nothing moves ("Normal" or "Off" when there is
 * nothing to tell). The dialog says in one plain sentence what the chip's words mean, then gives the numbers as
 * before, and with Dynamic ISF that the ISF in use also changes with BG.
 */
@Composable
fun SensitivityChipBlock(
    state: SensitivityUiState,
    modifier: Modifier = Modifier
) {
    var showSensitivityDialog by remember { mutableStateOf(false) }
    SensitivityChip(
        state = state,
        onClick = { showSensitivityDialog = true },
        modifier = modifier
    )
    if (showSensitivityDialog) {
        val summary = sensitivitySummary(state.ratio, isEnabled = state.isEnabled, hasData = state.hasData)
        val variableIsf = if (state.isVariableIsf) stringResource(UiStrings.sensitivity_summary_variable_isf) else ""
        OkCancelDialog(
            title = stringResource(CoreUiStrings.sensitivity),
            // Paragraphs: the sentence, the numbers, the note
            message = listOf(summary, state.dialogText, variableIsf).filter { it.isNotEmpty() }.joinToString("\n\n"),
            onConfirm = { showSensitivityDialog = false },
            onDismiss = { showSensitivityDialog = false }
        )
    }
}
