package app.aaps.ui.compose.configuration

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.TonalIcon
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.SyncBadge
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.plugin.HardwarePumpConfirmation

/**
 * The plugin categories, each with its enabled plugins.
 *
 * Two things happen in a category. A tap on an enabled plugin opens it: its screen, or its settings
 * when it has no screen. The ⇄ button opens the category screen, where the plugins are switched. Only
 * the button asks for the settings password, through [NavigationRequest.PluginCategory]: this list
 * shows nothing that is not shown elsewhere without a password, and plugin screens were never protected.
 *
 * Opening a plugin is far more common than switching one, so opening has the whole line and switching
 * has the button. The plugins were chips under the category name before, and the rest of the row
 * switched them: the chips were as loud as the names, and the common action was the small target.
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
                .padding(paddingValues),
            contentPadding = PaddingValues(vertical = AapsSpacing.small)
        ) {
            items(items = categories, key = { "cat_${it.type}" }) { category ->
                // A card for each category, with the same spacing as the plugin cards of the category
                // screen. With thin lines between the categories, the lines were the loudest thing on the
                // screen, and the further plugins of a category did not look like they belonged to it.
                AapsCard(modifier = Modifier.padding(horizontal = AapsSpacing.medium, vertical = AapsSpacing.small)) {
                    Category(
                        category = category,
                        onChange = { onNavigate(NavigationRequest.PluginCategory(category.type)) },
                        onNavigate = onNavigate
                    )
                }
            }
        }
    }
}

/**
 * One category, inside its card: its icon and name, the first enabled plugin and the ⇄ button on one
 * line, then a line for each further plugin. The button is only on the first line, so it reads as the
 * category's.
 */
@Composable
private fun Category(
    category: ConfigCategoryUiModel,
    onChange: () -> Unit,
    onNavigate: (NavigationRequest) -> Unit
) {
    val categoryName = stringResource(category.titleRes)
    val row = category.enabledRow
    val first = row.items.firstOrNull()
    // The further lines are 48 dp tall to be tapped, which already leaves space above their names.
    val hasFurtherLines = row.items.size > 1 || row.moreCount > 0

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .opens(first, onNavigate, onChange)
                .padding(
                    start = AapsSpacing.large,
                    top = AapsSpacing.medium,
                    bottom = if (hasFurtherLines) AapsSpacing.small else AapsSpacing.medium,
                    end = AapsSpacing.small
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // On a tonal circle, so the filled and the outlined category icons look like one set, and in
            // the colour of the category name, which belongs to it. Grey for an empty category, so it does
            // not look active.
            TonalIcon(
                icon = category.categoryIcon ?: Icons.Default.Settings,
                color = if (first != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                enabled = first != null
            )
            Spacer(modifier = Modifier.width(AapsSpacing.large))
            Column(modifier = Modifier.weight(1f)) {
                // The category is the small label: people look for the plugin, the category only says where.
                // In the accent colour, because size alone did not tell the label from the plugin: both
                // lines read as grey-white at a small font scale, and names repeat ("Loop" over "Loop").
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = categoryName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    // Synced (master-linked) category: the same PhonelinkRing badge used on synced preference rows.
                    SyncBadge(visible = category.synced, modifier = Modifier.padding(start = AapsSpacing.small))
                }
                Spacer(modifier = Modifier.height(AapsSpacing.extraSmall))
                if (first != null) PluginName(first.name)
                else PluginName(stringResource(UiStrings.configuration_no_plugin), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ChangeButton(categoryName = categoryName, onClick = onChange)
        }
        row.items.drop(1).forEach { item ->
            FurtherLine(modifier = Modifier.opens(item, onNavigate, onChange)) { PluginName(item.name) }
        }
        if (row.moreCount > 0) {
            FurtherLine(modifier = Modifier.clickable(onClick = onChange)) {
                PluginName(stringResource(UiStrings.configuration_more_plugins, row.moreCount), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The size of [TonalIcon]. */
private val categoryIconSize = 40.dp

/** From the edge of the card to the names. */
private val nameIndent = AapsSpacing.large + categoryIconSize + AapsSpacing.large

/**
 * What a tap on the line of [item] does.
 *
 * A plugin opens its screen, or its settings when it has no screen. A plugin with neither takes no tap:
 * its line has no ripple, and a screen reader reads it as one piece of text. An empty category ([item]
 * is null) can only be changed, so its line does what the button does.
 */
@Composable
private fun Modifier.opens(item: EnabledPluginItem?, onNavigate: (NavigationRequest) -> Unit, onChange: () -> Unit): Modifier {
    if (item == null) return clickable(onClickLabel = stringResource(CoreUiStrings.change), onClick = onChange)
    return when (item.shortcut) {
        PluginShortcut.SCREEN   -> clickable(onClickLabel = stringResource(CoreUiStrings.open_plugin)) {
            onNavigate(NavigationRequest.Plugin(item.pluginId))
        }

        PluginShortcut.SETTINGS -> clickable(onClickLabel = stringResource(CoreUiStrings.settings)) {
            onNavigate(NavigationRequest.PluginPreferences(item.pluginId))
        }

        PluginShortcut.NONE     -> semantics(mergeDescendants = true) {}
    }
}

/**
 * A line under the first one, with its text where the names start. It is tall enough to be tapped.
 *
 * A thin line above it, from the names to the end, so the lines of a card read as rows of a list.
 * Without it the names floated in the card, far apart.
 */
@Composable
private fun FurtherLine(modifier: Modifier, content: @Composable () -> Unit) {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(start = nameIndent, end = AapsSpacing.large)
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = LocalMinimumInteractiveComponentSize.current)
            .then(modifier)
            .padding(start = nameIndent, end = AapsSpacing.large),
        contentAlignment = Alignment.CenterStart
    ) {
        content()
    }
}

/** The same size as the plugin names on the cards of the category screen. */
@Composable
private fun PluginName(text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = color,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * Opens the category screen, where the plugins are switched. An icon, not the word, because the word
 * would stand on every line and some translations are long. The label names the category, so a screen
 * reader does not read a list of buttons that all say the same; it is also shown when the button is held.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeButton(categoryName: String, onClick: () -> Unit) {
    val label = stringResource(UiStrings.configuration_change_plugins, categoryName)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Default.SwapHoriz,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
