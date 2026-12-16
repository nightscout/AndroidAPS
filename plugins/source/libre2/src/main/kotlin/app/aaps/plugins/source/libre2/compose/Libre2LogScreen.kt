package app.aaps.plugins.source.libre2.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import app.aaps.plugins.source.libre2.R
import app.aaps.plugins.source.libre2.logs.Libre2LogEntries
import app.aaps.core.ui.compose.AapsSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter

/** How often the log screen reads the lines again while it is open. */
private const val LOG_REFRESH_MILLIS = 5_000L

/**
 * What the Libre 2 driver wrote, read only, newest first.
 *
 * The lines come from `AndroidAPS.log` through [Libre2LogViewModel]. [reloads] is increased by the
 * refresh button in the toolbar. [onLinesChanged] gives the lines to the share button.
 *
 * Written after `DexcomG7LogScreen` of the Dexcom G7 driver in nightscout/AndroidAPS (branch `dexcom`).
 */
@Composable
fun Libre2LogScreen(
    viewModel: Libre2LogViewModel,
    reloads: Int,
    onLinesChanged: (List<String>) -> Unit,
    modifier: Modifier = Modifier
) {
    var lines by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(reloads) {
        while (true) {
            val read = viewModel.read()
            lines = read
            onLinesChanged(read)
            delay(LOG_REFRESH_MILLIS)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = AapsSpacing.extraLarge),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
    ) {
        Text(
            text = stringResource(R.string.libre2_log_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val current = lines
        when {
            current == null   -> Unit
            current.isEmpty()   -> Text(stringResource(R.string.libre2_log_empty))
            else              -> Libre2LogContent(current)
        }
    }
}

/**
 * The lines of the log, newest first.
 *
 * While the list is at the top, new lines come in at the top. When the person scrolls down to read
 * something, the list stays where it is.
 */
@Composable
private fun Libre2LogContent(lines: List<String>, modifier: Modifier = Modifier) {
    val entries = remember(lines) { Libre2LogEntries.newestFirst(lines) }
    val listState = rememberLazyListState()
    var following by remember { mutableStateOf(true) }

    // Only a scroll changes the follow state. New lines that push the list down do not.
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
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
    ) {
        Text(
            text = pluralStringResource(R.plurals.libre2_log_count, entries.size, entries.size),
            style = MaterialTheme.typography.labelMedium
        )
        SelectionContainer {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(entries, key = { it.key }) { entry ->
                    // Long lines wrap. A phone screen is narrow.
                    Text(
                        text = entry.text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
