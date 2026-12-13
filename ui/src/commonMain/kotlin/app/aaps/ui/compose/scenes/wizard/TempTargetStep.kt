package app.aaps.ui.compose.scenes.wizard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TTPreset
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.scenes.TempTargetEditor

/**
 * @param toUnits a target in mg/dL as the editor shows it, in [units]
 * @param onTargetChange gets the target entered, in [units]
 * @param formatBg a target in mg/dL in the user's units, without the unit
 * @see TempTargetStepPreview
 */
@Composable
internal fun TempTargetStep(
    state: SceneWizardViewModel.WizardState,
    onToggle: (Boolean) -> Unit,
    units: GlucoseUnit,
    toUnits: (Double) -> Double,
    onTargetChange: (Double) -> Unit,
    ttPresets: List<TTPreset>,
    formatBg: (Double) -> String,
    onCopyPreset: (TTPreset) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit
) {
    WizardStepLayout(
        secondaryButton = WizardButton(text = stringResource(CoreUiStrings.back), onClick = onBack),
        primaryButton = WizardButton(text = stringResource(CoreUiStrings.next), onClick = onNext)
    ) {
        Text(
            text = stringResource(CoreUiStrings.temporary_target),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(CoreUiStrings.scene_wizard_tt_info),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ActionToggle(
            label = stringResource(CoreUiStrings.scene_wizard_include_action, stringResource(CoreUiStrings.temporary_target)),
            checked = state.ttEnabled,
            onCheckedChange = onToggle
        )
        AnimatedVisibility(
            visible = state.ttEnabled,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
                TempTargetEditor(
                    targetInUnits = toUnits(state.ttAction.targetMgdl),
                    units = units,
                    onTargetChange = onTargetChange,
                    ttPresets = ttPresets,
                    formatBg = formatBg,
                    onCopyPreset = onCopyPreset
                )
            }
        }
    }
}
