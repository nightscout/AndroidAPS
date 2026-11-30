package app.aaps.ui.compose.configuration

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.SyncBadge
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.plugin.HardwarePumpConfirmation

/**
 * The plugin categories, each with its enabled plugins under the name.
 *
 * Two things happen on a row. The enabled plugins are chips that open the plugin directly. A tap on
 * the rest of the row opens the category screen, where the plugins are switched. Only that second
 * part asks for the settings password, through [NavigationRequest.PluginCategory]: this list shows
 * nothing that is not shown elsewhere without a password, and plugin screens were never protected.
 *
 * @param onNavigate opens a category, a plugin's screen or a plugin's settings
 */
@Composable
fun ConfigurationScreen(
    categories: List<ConfigCategoryUiModel>,
    hardwarePumpConfirmation: HardwarePumpConfirmation?,
    onNavigateBack: () -> Unit,
    onNavigate: (NavigationRequest) -> Unit,
    onConfirmHardwarePump: () -> Unit,
    onDismissHardwarePump: () -> Unit,
) {
    if (hardwarePumpConfirmation != null) {
        OkCancelDialog(
            title = stringResource(CoreUiStrings.confirmation),
            message = hardwarePumpConfirmation.message,
            onConfirm = onConfirmHardwarePump,
            onDismiss = onDismissHardwarePump
        )
    }

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(CoreUiStrings.nav_configuration)) },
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            categories.forEachIndexed { index, category ->
                item(key = "cat_${category.type}") {
                    Column {
                        // A thin line between categories, from the name to the edge, so the icon column stays
                        // free. With chips under the names, the categories ran into each other without it.
                        if (index > 0) HorizontalDivider(modifier = Modifier.padding(start = AapsSpacing.xxLarge + nameIndent))
                        CategoryRow(
                            category = category,
                            onOpenCategory = { onNavigate(NavigationRequest.PluginCategory(category.type)) },
                            onNavigate = onNavigate
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(
    category: ConfigCategoryUiModel,
    onOpenCategory: () -> Unit,
    onNavigate: (NavigationRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val categoryName = stringResource(category.titleRes)
    val iconPainter = rememberVectorPainter(category.categoryIcon ?: Icons.Default.Settings)
    val row = category.enabledRow
    // A chip is laid out 48 dp tall for its touch area but drawn 32 dp tall, so the lowest 8 dp of it
    // is empty already. The smaller bottom padding keeps the space under the chips as wide as the space
    // above the category name.
    val hasChips = row.moreCount > 0 || row.items.any { it.shortcut != PluginShortcut.NONE }

    Column(
        modifier = modifier
            .fillMaxWidth()
            // The chips open the plugins, so the row says what it does itself: it changes them.
            .clickable(onClickLabel = stringResource(CoreUiStrings.change), onClick = onOpenCategory)
            .padding(
                start = AapsSpacing.xxLarge,
                top = AapsSpacing.large,
                bottom = if (hasChips) AapsSpacing.small else AapsSpacing.large,
                end = AapsSpacing.small
            )
    ) {
        // The icon and the chevron stay on the line of the name. Centred on the whole row they would sit
        // between the name and the chips, because the chip line is 48 dp tall.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = iconPainter,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(categoryIconSize)
            )
            Spacer(modifier = Modifier.width(AapsSpacing.extraLarge))
            // One step above the chip text, so the name reads as the heading of its plugins. The same size
            // as the plugin names on the cards of the category screen.
            Text(
                text = categoryName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            // Synced (master-linked) category: the same PhonelinkRing badge used on synced preference rows.
            SyncBadge(visible = category.synced, modifier = Modifier.padding(end = AapsSpacing.medium))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = AapsSpacing.large)
            )
        }
        // Under the name, past the icon and the space after it.
        Box(modifier = Modifier.padding(start = nameIndent, end = AapsSpacing.large)) {
            EnabledPlugins(row = row, onNavigate = onNavigate, onMore = onOpenCategory)
        }
    }
}

private val categoryIconSize = 24.dp

/** From the start padding of a row to its category name. The chips and the dividers start there too. */
private val nameIndent = categoryIconSize + AapsSpacing.extraLarge

/**
 * The enabled plugins under a category name.
 *
 * A plugin that opens something is a chip with one action, and all chips look the same: a chip opens
 * the plugin, which is its screen, or its settings when it has no screen. There is no icon on a chip.
 * ↗ on every chip said nothing and means leaving the app, and a gear on the chips that open settings
 * was read as "only this plugin has settings".
 *
 * There is no second button inside a chip, because a chip is only 32 dp tall and two targets in it
 * would each be far below the 48 dp minimum. The settings of a plugin with a screen are one tap
 * further, behind the gear on that screen.
 *
 * A plugin with neither is plain text. "+N" opens the category, the same as the rest of the row.
 */
@Composable
private fun EnabledPlugins(
    row: EnabledPluginsRow,
    onNavigate: (NavigationRequest) -> Unit,
    onMore: () -> Unit
) {
    if (row.items.isEmpty() && row.moreCount == 0) {
        PlainName("-")
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        row.items.forEach { item ->
            when (item.shortcut) {
                PluginShortcut.SCREEN   -> PluginChip(
                    name = item.name,
                    actionLabel = stringResource(CoreUiStrings.open_plugin),
                    onClick = { onNavigate(NavigationRequest.Plugin(item.pluginId)) }
                )

                PluginShortcut.SETTINGS -> PluginChip(
                    name = item.name,
                    actionLabel = stringResource(CoreUiStrings.settings),
                    onClick = { onNavigate(NavigationRequest.PluginPreferences(item.pluginId)) }
                )

                PluginShortcut.NONE     -> PlainName(item.name)
            }
        }
        if (row.moreCount > 0) {
            AssistChip(
                onClick = onMore,
                label = { Text(stringResource(UiStrings.configuration_more_plugins, row.moreCount)) }
            )
        }
    }
}

/**
 * The two kinds of chip differ only for a screen reader: the plugin's name is read as the chip's text,
 * and [actionLabel] after it as "double tap to ...", so a blind user still hears where a chip goes.
 */
@Composable
private fun PluginChip(
    name: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = { Text(text = name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        // action = null keeps the chip's own click: only the label is added to it.
        modifier = Modifier.semantics { onClick(label = actionLabel, action = null) }
    )
}

@Composable
private fun PlainName(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}
