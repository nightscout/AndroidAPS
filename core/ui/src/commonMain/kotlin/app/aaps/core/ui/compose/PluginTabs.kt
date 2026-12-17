package app.aaps.core.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign

/**
 * One tab of [PluginTabsContent].
 *
 * @param title the label on the tab
 * @param key names the tab, so the chosen one stays chosen when a tab before it comes or goes
 * @param content what the tab shows. It may set the toolbar: only the selected tab is on screen, so it owns the
 *        toolbar while it is selected, and a tab chosen again sets it again.
 */
class PluginTab(val title: String, val key: String = title, val content: @Composable () -> Unit)

/** Which tab of [PluginTabsContent] is chosen. A plugin that opens a tab itself keeps one and calls [select]. */
@Stable
class PluginTabsState internal constructor(selectedKey: String? = null) {

    internal var selectedKey: String? by mutableStateOf(selectedKey)

    /**
     * Opens the tab with this [PluginTab.key]. The tab may still be missing: the first tab is shown until it is there.
     */
    fun select(key: String) {
        selectedKey = key
    }

    internal companion object {

        val Saver = Saver<PluginTabsState, String>(save = { it.selectedKey }, restore = { PluginTabsState(it) })
    }
}

@Composable
fun rememberPluginTabsState(): PluginTabsState = rememberSaveable(saver = PluginTabsState.Saver) { PluginTabsState() }

/**
 * Tabs on top of a plugin's own screen, with the look of the statistics screen. Made for CGM drivers (the
 * device's status and controls on the first tab, its BG list on the next), and open to any plugin screen.
 *
 * No swipe between tabs, unlike statistics: each tab may own the toolbar (the BG list has its own selection mode),
 * and a swipe would show two tabs at once.
 *
 * Tabs may come and go. When the chosen one goes, the first tab is shown, and stays chosen when the other comes back.
 */
@Composable
fun PluginTabsContent(tabs: List<PluginTab>, modifier: Modifier = Modifier, state: PluginTabsState = rememberPluginTabsState()) {
    val chosen = tabs.indexOfFirst { it.key == state.selectedKey }
    val current = chosen.coerceAtLeast(0)
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.selectedKey, chosen) {
        if (chosen < 0 && state.selectedKey != null && state.selectedKey == shown) state.selectedKey = null
        shown = tabs[current].key
    }
    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = current) {
            tabs.forEachIndexed { index, tab ->
                Tab(
                    selected = current == index,
                    onClick = { state.select(tab.key) },
                    text = { Text(text = tab.title, maxLines = 2, textAlign = TextAlign.Center) }
                )
            }
        }
        Box(Modifier.fillMaxSize()) {
            // A new composition per tab, so the tab's effects (its toolbar first) run again when it is chosen
            key(tabs[current].key) { tabs[current].content() }
        }
    }
}
