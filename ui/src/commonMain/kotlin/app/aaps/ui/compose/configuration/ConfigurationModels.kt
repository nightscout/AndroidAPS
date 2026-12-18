package app.aaps.ui.compose.configuration

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ConfigPluginUiModel

/**
 * Immutable UI model for a plugin category in the configuration screen.
 */
@Immutable
data class ConfigCategoryUiModel(
    val type: PluginType,
    val titleRes: TextRef,
    val plugins: List<ConfigPluginUiModel>,
    /** Headings above some of the [plugins], by the place of the plugin in the list. Empty when the category has no groups. */
    val headings: Map<Int, TextRef> = emptyMap(),
    val isMultiSelect: Boolean,
    /** The enabled plugins listed in the category. Built by [enabledPluginsRow]. */
    val enabledRow: EnabledPluginsRow,
    val categoryIcon: ImageVector?,
    /** True only on a client for a category whose selection syncs to the master — drives the sync badge. */
    val synced: Boolean = false
)

/** What a tap on an enabled plugin in a category opens. */
enum class PluginShortcut {

    /** The plugin's own screen. Its top bar has the settings button. */
    SCREEN,

    /** The plugin's settings, for a plugin that has settings but no screen. */
    SETTINGS,

    /** Nothing. The plugin has neither, so its line takes no tap. */
    NONE
}

@Immutable
data class EnabledPluginItem(
    val pluginId: String,
    val name: String,
    val shortcut: PluginShortcut
)

/**
 * The enabled plugins as a category lists them, one line each.
 *
 * @property items at most [MAX_ROW_ITEMS] of the enabled plugins
 * @property moreCount how many more plugins are enabled. The category screen lists them all.
 */
@Immutable
data class EnabledPluginsRow(
    val items: List<EnabledPluginItem>,
    val moreCount: Int
)

/** At most this many plugins in a category, so it stays short. The rest are one "+N" line. */
private const val MAX_ROW_ITEMS = 3

/**
 * Builds the list of enabled plugins of a category.
 *
 * Only enabled plugins are on it. What a plugin opens follows the same flags as the buttons on its
 * card in the category screen, so simple mode and the client rules stay as they are there: a plugin
 * with a screen opens the screen, and a plugin with only settings opens the settings.
 *
 * Plugins that open something come first. A plugin that is only a name must not push one with a
 * screen behind the "+N".
 */
fun enabledPluginsRow(plugins: List<ConfigPluginUiModel>): EnabledPluginsRow {
    val enabled = plugins.filter { it.isEnabled }.map { plugin ->
        val shortcut = when {
            plugin.hasContent      -> PluginShortcut.SCREEN
            plugin.showPreferences -> PluginShortcut.SETTINGS
            else                   -> PluginShortcut.NONE
        }
        EnabledPluginItem(pluginId = plugin.id, name = plugin.name, shortcut = shortcut)
    }
    // sortedBy is stable, so the plugins in each group keep the order of the category.
    val ordered = enabled.sortedBy { it.shortcut == PluginShortcut.NONE }
    return EnabledPluginsRow(
        items = ordered.take(MAX_ROW_ITEMS),
        moreCount = (ordered.size - MAX_ROW_ITEMS).coerceAtLeast(0)
    )
}
