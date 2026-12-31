package app.aaps.ui.compose.scenesSheet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.scenes.SceneDraft
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsListItem
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.StepButtons
import app.aaps.core.ui.compose.TonalIcon
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.scenes.SceneIcons

/**
 * The card at the top of the scenes sheet.
 *
 * With a scene running: its profile percentage, target, SMB and end, changed with −/+ and applied together by Apply,
 * which shows the master's confirmation first. A changed value is drawn in the accent colour, so it is clear what Apply
 * changes. End ends the scene, as the banner does.
 *
 * With no scene running: the Ongoing scene, closed until tapped. Open, it shows the same rows from what the phone has
 * now, and Start starts a scene of the values that were changed. It always ends: an hour from when the card opened,
 * until the end is moved.
 *
 * Only shown with its buttons to a role the master would accept a scene from; the running scene's values stay readable.
 */
@Composable
internal fun SceneCard(
    card: SceneCardState,
    formatTarget: (Double) -> String,
    formatTime: (Long) -> String,
    now: () -> Long,
    onApply: (SceneChange) -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val allowed = LocalClientRole.current.allows(ElementType.SCENE.role)
    if (card.ongoing && !allowed) return
    var draft by remember(card.base, card.ongoing) {
        mutableStateOf(if (card.ongoing) SceneDraft.ongoing(card.base, now()) else SceneDraft.running(card.base))
    }
    val editable = allowed && card.disabledReason == null
    val sceneColor = ElementType.SCENE.color()
    val rows: @Composable () -> Unit = {
        SceneCardRows(
            draft = draft,
            units = card.units,
            startTargetMgdl = card.startTargetMgdl,
            editable = editable,
            formatTarget = formatTarget,
            formatTime = formatTime,
            now = now,
            onDraft = { draft = it }
        )
    }
    if (card.ongoing) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Column(modifier = modifier.fillMaxWidth()) {
            AapsListItem(
                headlineContent = { Text(text = card.name, color = sceneColor) },
                supportingContent = {
                    Text(text = card.disabledReason ?: stringResource(CoreUiStrings.scene_ongoing_summary), color = MaterialTheme.colorScheme.onSurfaceVariant)
                },
                leadingContent = { TonalIcon(icon = SceneIcons.fromKey(card.iconKey).icon, color = sceneColor) },
                trailingContent = { Icon(imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.clickable { expanded = !expanded }
            )
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)) {
                    rows()
                    SceneCardButtons(
                        applyLabel = stringResource(CoreUiStrings.scene_start),
                        canApply = editable && draft.canApply,
                        onApply = { onApply(draft.toChange()) },
                        onEnd = null
                    )
                }
            }
        }
    } else {
        ElevatedCard(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.small)
        ) {
            Column(
                modifier = Modifier.padding(vertical = AapsSpacing.large),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = AapsSpacing.large),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)
                ) {
                    TonalIcon(icon = SceneIcons.fromKey(card.iconKey).icon, color = sceneColor)
                    Text(text = card.name, style = MaterialTheme.typography.titleMedium, color = sceneColor)
                }
                rows()
                card.disabledReason?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = AapsSpacing.large)
                    )
                }
                if (allowed)
                    SceneCardButtons(
                        applyLabel = stringResource(CoreUiStrings.scene_apply),
                        canApply = editable && draft.canApply,
                        onApply = { onApply(draft.toChange()) },
                        onEnd = onEnd.takeIf { card.disabledReason == null }
                    )
            }
        }
    }
}

/** Profile percentage, target, SMB and end, each with its −/+ (SMB with a switch) */
@Composable
private fun SceneCardRows(
    draft: SceneDraft,
    units: GlucoseUnit,
    startTargetMgdl: Double,
    editable: Boolean,
    formatTarget: (Double) -> String,
    formatTime: (Long) -> String,
    now: () -> Long,
    onDraft: (SceneDraft) -> Unit
) {
    val values = draft.values
    val base = draft.base
    StepRow(
        label = stringResource(CoreUiStrings.scene_editor_percentage),
        value = stringResource(CoreUiStrings.units_format_percent, values.percentage),
        changed = values.percentage != base.percentage,
        stepText = stringResource(CoreUiStrings.units_format_percent, SceneDraft.PERCENTAGE_STEP.toInt()),
        canDecrease = editable && draft.canStepPercentage(-1),
        canIncrease = editable && draft.canStepPercentage(1),
        onStep = { onDraft(draft.stepPercentage(it)) }
    )
    StepRow(
        label = stringResource(CoreUiStrings.scene_editor_target),
        value = values.targetMgdl?.let(formatTarget) ?: stringResource(CoreUiStrings.scene_target_none),
        changed = values.targetMgdl != base.targetMgdl,
        stepText = formatTarget(if (units == GlucoseUnit.MMOL) SceneDraft.MMOL_STEP * Constants.MMOLL_TO_MGDL else SceneDraft.MGDL_STEP),
        canDecrease = editable && draft.canStepTarget(-1, units, startTargetMgdl),
        canIncrease = editable && draft.canStepTarget(1, units, startTargetMgdl),
        onStep = { onDraft(draft.stepTarget(it, units, startTargetMgdl)) }
    )
    val smbLabel = stringResource(CoreUiStrings.smb_shortname)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = values.smb, enabled = editable, role = Role.Switch, onValueChange = { onDraft(draft.toggleSmb()) })
            .padding(horizontal = AapsSpacing.large),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = smbLabel, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        // The row is the tap target, so the switch only shows the state
        Switch(checked = values.smb, onCheckedChange = null, enabled = editable)
    }
    StepRow(
        label = stringResource(CoreUiStrings.scene_change_ends),
        value = values.endsAt?.let(formatTime) ?: stringResource(CoreUiStrings.scene_until_ended),
        // The Ongoing scene always sets its end, so it is not shown as changed
        changed = !draft.ongoing && values.endsAt != base.endsAt,
        stepText = stringResource(CoreUiStrings.format_mins, T.msecs(SceneDraft.END_STEP_MS).mins().toInt()),
        canDecrease = editable && draft.canStepEnd(-1, now()),
        canIncrease = editable && draft.canStepEnd(1, now()),
        onStep = { onDraft(draft.stepEnd(it, now())) }
    )
}

/** A label, its value, and the −/+ that step it */
@Composable
private fun StepRow(
    label: String,
    value: String,
    changed: Boolean,
    stepText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onStep: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AapsSpacing.large),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (changed) FontWeight.Bold else null,
            color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End
        )
        StepButtons(
            decreaseDescription = stringResource(CoreUiStrings.a11y_min_button_description, label, stepText),
            increaseDescription = stringResource(CoreUiStrings.a11y_plus_button_description, label, stepText),
            canDecrease = canDecrease,
            canIncrease = canIncrease,
            onStep = onStep
        )
    }
}

/** End (only for a running scene) and Apply or Start */
@Composable
private fun SceneCardButtons(applyLabel: String, canApply: Boolean, onApply: () -> Unit, onEnd: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AapsSpacing.large),
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium, Alignment.End)
    ) {
        if (onEnd != null) OutlinedButton(onClick = onEnd) { Text(stringResource(CoreUiStrings.scene_deactivate)) }
        Button(onClick = onApply, enabled = canApply) { Text(applyLabel) }
    }
}
