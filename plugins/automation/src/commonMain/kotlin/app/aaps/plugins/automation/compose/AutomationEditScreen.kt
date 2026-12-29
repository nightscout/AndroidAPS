package app.aaps.plugins.automation.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.Scene
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsListItem
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.reorderActions
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.automation.AutomationStrings
import app.aaps.plugins.automation.actions.Action
import app.aaps.plugins.automation.compose.actions.ActionEditor
import sh.calvin.reorderable.ReorderableColumn

/**
 * @see PreviewAutomationEditScreenNew
 * @see PreviewAutomationEditScreenEdit
 * @see PreviewAutomationEditScreenReadOnly
 * @see PreviewAutomationEditScreenUserAction
 */
@Composable
fun AutomationEditScreen(
    state: AutomationEditUiState,
    liveActions: List<Action>,
    profileNames: List<String>,
    sceneOptions: List<Scene>,
    tick: Int,
    onTitleChange: (String) -> Unit,
    onUserActionChange: (Boolean) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onEditTrigger: () -> Unit,
    onAddAction: () -> Unit,
    onRemoveAction: (index: Int) -> Unit,
    onMoveAction: (from: Int, to: Int) -> Unit,
    onActionChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    @Suppress("UNUSED_EXPRESSION") tick
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            if (state.readOnly) ReadOnlyChip()
            BasicsSection(state, onTitleChange, onUserActionChange, onEnabledChange)
            ConditionSection(state, onEditTrigger)
            ActionsSection(
                state = state,
                liveActions = liveActions,
                readOnly = state.readOnly,
                profileNames = profileNames,
                sceneOptions = sceneOptions,
                tick = tick,
                onRemoveAction = onRemoveAction,
                onMoveAction = onMoveAction,
                onAddAction = onAddAction,
                onActionChanged = onActionChanged
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ReadOnlyChip() {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(stringResource(AutomationStrings.automation_read_only)) },
        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
        colors = AssistChipDefaults.assistChipColors(
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledLabelColor = MaterialTheme.colorScheme.onSurface,
            disabledLeadingIconContentColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
private fun BasicsSection(
    state: AutomationEditUiState,
    onTitleChange: (String) -> Unit,
    onUserActionChange: (Boolean) -> Unit,
    onEnabledChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = state.title,
            onValueChange = onTitleChange,
            label = { Text(stringResource(AutomationStrings.taskname)) },
            singleLine = true,
            isError = state.titleError,
            enabled = !state.readOnly,
            supportingText = if (state.titleError) {
                { Text(stringResource(AutomationStrings.automation_missing_task_name)) }
            } else null,
            modifier = Modifier.fillMaxWidth()
        )
        AapsCard(modifier = Modifier.fillMaxWidth()) {
            AapsListItem(
                headlineContent = { Text(stringResource(AutomationStrings.user_action)) },
                trailingContent = {
                    Switch(
                        checked = state.userAction,
                        onCheckedChange = onUserActionChange,
                        enabled = !state.readOnly
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            AapsListItem(
                headlineContent = { Text(stringResource(AutomationStrings.automation_enabled)) },
                trailingContent = {
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = onEnabledChange,
                        enabled = !state.readOnly
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun ConditionSection(
    state: AutomationEditUiState,
    onEditTrigger: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(AutomationStrings.condition).trimEnd(':'))
        AapsCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.hasTrigger) {
                    Text(
                        text = state.triggerDescription,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = stringResource(AutomationStrings.automation_missing_trigger),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!state.readOnly) {
                    OutlinedButton(onClick = onEditTrigger) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(AutomationStrings.edit_short))
                    }
                }
            }
        }
        if (state.preconditionsDescription.isNotEmpty()) {
            Surface(
                tonalElevation = 2.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = CardDefaults.elevatedShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(AutomationStrings.preconditions).trimEnd(':'),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = state.preconditionsDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionsSection(
    state: AutomationEditUiState,
    liveActions: List<Action>,
    readOnly: Boolean,
    profileNames: List<String>,
    sceneOptions: List<Scene>,
    tick: Int,
    onRemoveAction: (Int) -> Unit,
    onMoveAction: (from: Int, to: Int) -> Unit,
    onAddAction: () -> Unit,
    onActionChanged: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(AutomationStrings.action).trimEnd(':'))
        if (state.actions.isEmpty()) {
            Text(
                text = stringResource(AutomationStrings.automation_missing_action),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
        } else {
            // The order is the order the rule runs its actions in. A handle moves an action by dragging, and
            // gives a screen reader Move up / Move down, as in the rule list.
            val canMove = !readOnly && state.actions.size > 1
            ReorderableColumn(
                list = state.actions,
                onSettle = { from, to -> onMoveAction(from, to) },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) { index, actionUi, isDragging ->
                val action = liveActions.getOrNull(index)
                // Keyed by the action, so what an editor remembers does not stay behind at the old place
                if (action != null) key(action) {
                    val moveActions = reorderActions(index, state.actions.lastIndex) { from, to -> onMoveAction(from, to) }
                    ReorderableItem {
                        InlineActionCard(
                            actionUi = actionUi,
                            action = action,
                            readOnly = readOnly,
                            profileNames = profileNames,
                            sceneOptions = sceneOptions,
                            tick = tick,
                            isDragging = isDragging,
                            dragModifier = if (canMove) Modifier.draggableHandle().semantics { customActions = moveActions } else null,
                            onRemove = { onRemoveAction(index) },
                            onChange = onActionChanged
                        )
                    }
                }
            }
        }
        if (!readOnly) {
            OutlinedButton(
                onClick = onAddAction,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(AutomationStrings.add_short))
            }
        }
    }
}

@Composable
private fun InlineActionCard(
    actionUi: AutomationActionUi,
    action: Action,
    readOnly: Boolean,
    profileNames: List<String>,
    sceneOptions: List<Scene>,
    tick: Int,
    isDragging: Boolean,
    /** The drag handle's modifier, or null when the action cannot be moved */
    dragModifier: Modifier?,
    onRemove: () -> Unit,
    onChange: () -> Unit
) {
    val containerColor =
        if (actionUi.valid) MaterialTheme.colorScheme.surfaceContainer
        else MaterialTheme.colorScheme.errorContainer
    Surface(
        color = containerColor,
        shape = CardDefaults.elevatedShape,
        shadowElevation = if (isDragging) AapsSpacing.medium else 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                val icon = actionUi.icon
                if (icon != null) {
                    val tint = actionUi.elementType.color()
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp)
                    )
                }
                androidx.compose.foundation.layout.Box(modifier = Modifier.size(6.dp))
                Text(
                    text = actionUi.title.substringBefore(':').trim().ifEmpty { actionUi.title },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (!readOnly) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(CoreUiStrings.remove),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (dragModifier != null) {
                    IconButton(onClick = {}, modifier = dragModifier.size(32.dp)) {
                        Icon(
                            Icons.Default.DragHandle,
                            contentDescription = stringResource(CoreUiStrings.reorder),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (!readOnly) {
                ActionEditor(
                    action = action,
                    profileNames = profileNames,
                    sceneOptions = sceneOptions,
                    tick = tick,
                    onChange = onChange
                )
            }
        }
    }
}

// ---------- Previews ----------
