package app.aaps.plugins.sync.healthconnect.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.healthconnect.HealthConnectState
import app.aaps.plugins.sync.healthconnect.HealthConnectState.Status
import app.aaps.plugins.sync.log.LabelValueRow

/**
 * @param lastValue the time of the newest value that was written, or null when there is none yet
 * @see HealthConnectScreenPreview
 */
@Composable
internal fun HealthConnectScreenContent(
    state: HealthConnectState,
    lastValue: String?,
    onAllow: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AapsSpacing.extraLarge),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
    ) {
        val status = when (state.status) {
            Status.NOT_AVAILABLE -> SyncStrings.health_connect_unavailable
            Status.NO_PERMISSION -> SyncStrings.health_connect_no_permission
            Status.READY         -> SyncStrings.health_connect_ready
            Status.FAILED        -> SyncStrings.health_connect_failed
        }
        Text(stringResource(status), style = MaterialTheme.typography.titleMedium)
        if (lastValue != null) LabelValueRow(label = stringResource(SyncStrings.health_connect_last_value), value = lastValue)
        if (state.status == Status.NO_PERMISSION)
            Button(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(SyncStrings.health_connect_allow)) }
        // Android does not show its question again after two refusals. The permission can still be given there.
        if (state.status != Status.NOT_AVAILABLE)
            OutlinedButton(onClick = onOpenHealthConnect, modifier = Modifier.fillMaxWidth()) { Text(stringResource(SyncStrings.health_connect_open)) }
        HealthConnectInfoText()
    }
}

/** What AAPS does with Health Connect. The same text here and on the screen that Health Connect opens. */
@Composable
internal fun HealthConnectInfoText() {
    listOf(
        SyncStrings.health_connect_info_what,
        SyncStrings.health_connect_info_who,
        SyncStrings.health_connect_info_twice,
        SyncStrings.health_connect_info_off
    ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
}

@Preview(showBackground = true)
@Composable
private fun HealthConnectScreenPreview() {
    MaterialTheme {
        HealthConnectScreenContent(HealthConnectState(Status.NO_PERMISSION), lastValue = null, onAllow = {}, onOpenHealthConnect = {})
    }
}
