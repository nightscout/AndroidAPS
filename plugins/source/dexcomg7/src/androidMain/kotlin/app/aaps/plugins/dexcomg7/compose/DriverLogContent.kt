package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.logs.DriverLogEntries
import kotlinx.coroutines.flow.filter

/**
 * The lines of a driver log, newest first, for both log screens.
 *
 * While the list is at the top, new lines come in at the top. Once the person scrolls down to read
 * something, the list stays where it is.
 *
 * @param lines the lines as `DriverLogReader` gives them, oldest first
 */
@Composable
internal fun DriverLogContent(lines: List<String>, modifier: Modifier = Modifier) {
    val entries = remember(lines) { DriverLogEntries.newestFirst(lines) }
    val listState = rememberLazyListState()
    var following by remember { mutableStateOf(true) }

    // Only a scroll moves the follow state. New lines that push the list down do not.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .filter { inProgress -> !inProgress }
            .collect { following = listState.firstVisibleItemIndex == 0 }
    }
    LaunchedEffect(entries) {
        if (following && entries.isNotEmpty()) listState.scrollToItem(0)
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.small),
    ) {
        Text(
            text = stringResource(DexcomG7Strings.cgm_driver_log_count, entries.size),
            style = MaterialTheme.typography.labelMedium,
        )
        SelectionContainer {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(entries, key = { it.key }) { entry ->
                    // Long lines wrap rather than run off the side: a driver line can be a
                    // whole hex frame, and a phone is narrow.
                    Text(
                        text = entry.text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
