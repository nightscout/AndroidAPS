package app.aaps.ui.compose.configuration

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.ConfigPluginCard
import app.aaps.core.ui.compose.MasterOfflineBanner
import app.aaps.core.ui.compose.SelectionMode
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.masterEditingEnabled
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.plugin.HardwarePumpConfirmation
import app.aaps.ui.plugin.PluginSwitchConfirmation

@Composable
fun PluginCategoryScreen(
    category: ConfigCategoryUiModel?,
    hardwarePumpConfirmation: HardwarePumpConfirmation?,
    pluginSwitchConfirmation: PluginSwitchConfirmation?,
    onNavigateBack: () -> Unit,
    onNavigate: (NavigationRequest) -> Unit,
    onPluginEnableToggle: (pluginId: String, PluginType, Boolean) -> Unit,
    onConfirmHardwarePump: () -> Unit,
    onDismissHardwarePump: () -> Unit,
    onConfirmPluginSwitch: () -> Unit,
    onDismissPluginSwitch: () -> Unit,
) {
    if (pluginSwitchConfirmation != null) {
        OkCancelDialog(
            title = stringResource(CoreUiStrings.configbuilder_switch_confirmation_title),
            message = stringResource(
                CoreUiStrings.configbuilder_switch_confirmation,
                pluginSwitchConfirmation.fromName,
                pluginSwitchConfirmation.toName
            ),
            onConfirm = onConfirmPluginSwitch,
            onDismiss = onDismissPluginSwitch
        )
    }

    if (hardwarePumpConfirmation != null) {
        OkCancelDialog(
            title = stringResource(CoreUiStrings.confirmation),
            message = hardwarePumpConfirmation.message,
            onConfirm = onConfirmHardwarePump,
            onDismiss = onDismissHardwarePump
        )
    }

    val title = category?.titleRes?.let { stringResource(it) }.orEmpty()

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(CoreUiStrings.back)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        if (category == null) return@Scaffold

        val selectionMode =
            if (category.isMultiSelect) SelectionMode.MULTI_SELECT else SelectionMode.SINGLE_SELECT
        val hintRes = if (category.isMultiSelect) CoreUiStrings.configbuilder_pick_many_hint
        else CoreUiStrings.configbuilder_pick_one_hint
        val noneSelected = !category.isMultiSelect && category.plugins.none { it.isEnabled }
        // Offline-gating applies ONLY to synced categories — those control the master's selection, so they
        // need the master reachable. Non-synced categories (SYNC/GENERAL/pump/etc.) are local config and stay
        // editable offline (no banner, no gate). The master's selection is a setting, so a client also needs the
        // admin role to change it.
        val editingEnabled = !category.synced || masterEditingEnabled(ClientRole.Admin)

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (!editingEnabled) {
                item(key = "offline-banner") {
                    MasterOfflineBanner(editingEnabled = editingEnabled)
                }
            }
            item(key = "hint") {
                Text(
                    text = stringResource(hintRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = AapsSpacing.xxLarge,
                        vertical = AapsSpacing.large
                    )
                )
            }
            if (noneSelected) {
                item(key = "warning") {
                    NoSelectionWarning()
                }
            }
            category.plugins.forEachIndexed { index, plugin ->
                category.headings[index]?.let { heading ->
                    item(key = "heading-$index") { GroupHeading(heading) }
                }
                item(key = plugin.id) {
                    ConfigPluginCard(
                        plugin = plugin,
                        selectionMode = selectionMode,
                        onCardClick = {
                            onPluginEnableToggle(plugin.id, category.type, !plugin.isEnabled)
                        },
                        onSettingsClick = { onNavigate(NavigationRequest.PluginPreferences(plugin.id)) },
                        onOpenPluginClick = { onNavigate(NavigationRequest.Plugin(plugin.id)) },
                        editingEnabled = editingEnabled
                    )
                }
            }
        }
    }
}

/** The heading of a group of plugins in a category, such as the BG sources that connect to the sensor themselves. */
@Composable
private fun GroupHeading(text: TextRef) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            start = AapsSpacing.xxLarge,
            end = AapsSpacing.xxLarge,
            top = AapsSpacing.large,
            bottom = AapsSpacing.small
        )
    )
}

@Composable
private fun NoSelectionWarning() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(
            horizontal = AapsSpacing.medium,
            vertical = AapsSpacing.small
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(AapsSpacing.large)
        ) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = null,
                modifier = Modifier.padding(end = AapsSpacing.large)
            )
            Column {
                Text(
                    text = stringResource(CoreUiStrings.configbuilder_no_selection_warning),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
