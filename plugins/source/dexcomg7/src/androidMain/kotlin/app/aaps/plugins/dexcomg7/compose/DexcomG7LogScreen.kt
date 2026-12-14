package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import kotlinx.coroutines.delay

/** How often the log screen reads the lines again while it is open. */
private const val LOG_REFRESH_MILLIS = 5_000L

/**
 * What the ONE+ / G7 driver wrote, read only.
 *
 * The lines come from [DexcomG7Host.driverLog], the driver lines of `AndroidAPS.log`.
 * [DexcomG7Host.DriverLog.note] says where they come from, so a person knows what they are
 * reading. The lines are shown by [DriverLogContent], newest first.
 *
 * [reloads] is bumped by the refresh button in the toolbar.
 *
 * The idea follows `G7CommLog`, the communication log of the G7 plugin tab in nightscout/AndroidAPS
 * pull request 5397 (Dexcom G7 direct, by t1dude, commit `bec1b16ba20`), written again on this
 * driver. See the NOTICE file of `:plugins:source:dexcomg7:driver`.
 */
@Composable
fun DexcomG7LogScreen(
    host: DexcomG7Host,
    reloads: Int,
    onLinesChanged: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var log by remember { mutableStateOf<DexcomG7Host.DriverLog?>(null) }

    LaunchedEffect(reloads) {
        while (true) {
            val read = host.driverLog()
            log = read
            onLinesChanged(read.lines)
            delay(LOG_REFRESH_MILLIS)
        }
    }
    val lines = log?.lines.orEmpty()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = AapsSpacing.medium),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.small),
    ) {
        log?.let { current ->
            Text(
                text = stringResource(current.note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (lines.isEmpty()) {
            Text(stringResource(DexcomG7Strings.cgm_driver_log_empty))
        } else {
            DriverLogContent(lines)
        }
    }
}
