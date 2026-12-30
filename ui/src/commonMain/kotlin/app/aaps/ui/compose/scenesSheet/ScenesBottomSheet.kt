package app.aaps.ui.compose.scenesSheet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsListItem
import app.aaps.core.ui.compose.TonalIcon
import app.aaps.core.ui.compose.consumeOverscroll
import app.aaps.core.ui.compose.icons.IcAutomation
import app.aaps.core.ui.compose.masterEditingEnabled
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.rememberFullSheetState
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.compose.scenes.SceneIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScenesBottomSheet(
    onDismiss: () -> Unit,
    automationItems: List<AutomationActionItem>,
    onItemClick: (AutomationActionItem) -> Unit,
    sceneItems: List<SceneSheetItem> = emptyList(),
    onSceneClick: (String) -> Unit = {},
    onEditScenesClick: () -> Unit = {},
    /** The running scene, or the Ongoing one to start; null: no card (no profile yet) */
    sceneCard: SceneCardState? = null,
    formatTarget: (Double) -> String = { it.toString() },
    formatTime: (Long) -> String = { it.toString() },
    now: () -> Long = { 0L },
    onApplySceneChange: (SceneChange) -> Unit = {},
    onEndScene: () -> Unit = {}
) {
    val sheetState = rememberFullSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .consumeOverscroll()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(CoreUiStrings.scenes),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        onDismiss()
                        onEditScenesClick()
                    },
                    enabled = masterEditingEnabled(),
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResourceOrNull(ElementType.SCENE_MANAGEMENT.label()),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            sceneCard?.let { card ->
                SceneCard(
                    card = card,
                    formatTarget = formatTarget,
                    formatTime = formatTime,
                    now = now,
                    onApply = { change ->
                        onDismiss()
                        onApplySceneChange(change)
                    },
                    onEnd = {
                        onDismiss()
                        onEndScene()
                    }
                )
                if (automationItems.isNotEmpty()) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            }

            val automationColor = ElementType.AUTOMATION.color()
            automationItems.forEach { item ->
                val disabled = item.activationReason != null
                val itemAlpha = if (disabled) 0.5f else 1f
                AapsListItem(
                    headlineContent = {
                        Text(
                            text = item.title,
                            color = automationColor.copy(alpha = itemAlpha)
                        )
                    },
                    supportingContent = when {
                        disabled -> {
                            { Text(text = item.activationReason.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }

                        item.triggerIcons.isNotEmpty() || item.actionIcons.isNotEmpty() -> {
                            {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    item.triggerIcons.forEach { data ->
                                        val tint = data.elementType?.color() ?: MaterialTheme.colorScheme.onSurfaceVariant
                                        Icon(
                                            imageVector = data.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = tint
                                        )
                                    }
                                    if (item.triggerIcons.isNotEmpty() && item.actionIcons.isNotEmpty()) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .padding(horizontal = 2.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    item.actionIcons.forEach { data ->
                                        val tint = data.elementType?.color() ?: MaterialTheme.colorScheme.onSurfaceVariant
                                        Icon(
                                            imageVector = data.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = tint
                                        )
                                    }
                                }
                            }
                        }

                        else -> null
                    },
                    leadingContent = {
                        val firstIcon = item.firstActionIcon
                        if (firstIcon != null) {
                            val tint = firstIcon.elementType?.color() ?: automationColor
                            TonalIcon(
                                icon = firstIcon.icon,
                                color = tint.copy(alpha = itemAlpha)
                            )
                        } else {
                            TonalIcon(
                                icon = IcAutomation,
                                color = automationColor.copy(alpha = itemAlpha)
                            )
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = if (disabled) Modifier
                    else Modifier.clickable {
                        onDismiss()
                        onItemClick(item)
                    }
                )
            }

            // Scenes section
            if (sceneItems.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                val sceneColor = ElementType.SCENE.color()
                sceneItems.forEach { item ->
                    val disabled = item.activationReason != null
                    val itemAlpha = if (disabled) 0.5f else 1f
                    AapsListItem(
                        headlineContent = {
                            Text(
                                text = item.name,
                                color = sceneColor.copy(alpha = itemAlpha)
                            )
                        },
                        supportingContent = {
                            Text(
                                text = item.activationReason ?: item.summary,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        leadingContent = {
                            TonalIcon(
                                icon = SceneIcons.fromKey(item.iconKey).icon,
                                color = sceneColor.copy(alpha = itemAlpha)
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = if (disabled) Modifier
                        else Modifier.clickable {
                            onDismiss()
                            onSceneClick(item.id)
                        }
                    )
                }
            }
        }
    }
}
