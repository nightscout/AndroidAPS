package app.aaps.plugins.source.libre2.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import app.aaps.plugins.source.libre2.R
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
fun Libre2SensorPager(
    states: List<Libre2UiState>,
    selectedSerial: String?,
    onSelectSensor: (String) -> Unit,
    formatDate: (Long) -> String,
    onHistory: () -> Unit,
    onLog: () -> Unit,
    onScan: () -> Unit,
    onReconnect: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    if (states.isEmpty()) {
        Libre2Screen(
            state = Libre2UiState(), formatDate = formatDate, onHistory = onHistory, onLog = onLog, onScan = onScan,
            onReconnect = {}, onRemove = {}
        )
        return
    }
    val pagerState = rememberPagerState { states.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(selectedSerial, states.map { it.serial }) {
        val index = states.indexOfFirst { it.serial == selectedSerial }
        if (index >= 0) pagerState.scrollToPage(index)
        else onSelectSensor(states[pagerState.currentPage.coerceIn(states.indices)].serial)
    }
    LaunchedEffect(pagerState, states.map { it.serial }) {
        snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
            states.getOrNull(page)?.let { onSelectSensor(it.serial) }
        }
    }
    Column {
        if (states.size > 1) {
            ScrollableTabRow(selectedTabIndex = pagerState.currentPage.coerceIn(states.indices)) {
                states.forEachIndexed { index, state ->
                    Tab(
                        selected = pagerState.currentPage == index,
                        onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                        text = { Text(state.serial) }
                    )
                }
            }
        }
        HorizontalPager(
            state = pagerState,
            key = { states[it].serial },
            modifier = Modifier.weight(1f)
        ) { page ->
            val state = states[page]
            Libre2Screen(
                state = state, formatDate = formatDate, onHistory = onHistory, onLog = onLog, onScan = onScan,
                onReconnect = { onReconnect(state.serial) }, onRemove = { onRemove(state.serial) }
            )
        }
    }
}

/**
 * CGM screen modelled on the Trio CGM view: a large glucose header, then grouped rows for the
 * sensor and the connection, then the actions.
 */
@Composable
fun Libre2Screen(
    state: Libre2UiState,
    formatDate: (Long) -> String,
    onHistory: () -> Unit,
    onLog: () -> Unit,
    onScan: () -> Unit,
    onReconnect: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AapsSpacing.extraLarge),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraLarge)
    ) {
        GlucoseHeader(state)
        if (!state.hasSensor) {
            EmptyState()
        } else {
            Section(stringResource(R.string.libre2_section_sensor)) {
                InfoRow(stringResource(R.string.libre2_serial), state.serial)
                InfoRow(stringResource(R.string.libre2_type), stringResource(typeText(state.wearMinutes)))
                InfoRow(stringResource(R.string.libre2_status), stringResource(phaseText(state.phase)), phaseColor(state.phase))
                state.sensorStart?.let { InfoRow(stringResource(R.string.libre2_started), formatDate(it)) }
                state.warmupRemainingMinutes?.let { InfoRow(stringResource(R.string.libre2_warmup_left), duration(it)) }
                state.ageMinutes?.let { InfoRow(stringResource(R.string.libre2_age), duration(it)) }
                state.remainingMinutes?.takeIf { state.phase == Libre2Phase.ACTIVE || state.phase == Libre2Phase.SIGNAL_ERROR }?.let { InfoRow(stringResource(R.string.libre2_remaining), duration(it)) }
            }
            Section(stringResource(R.string.libre2_section_connection)) {
                InfoRow(
                    stringResource(R.string.libre2_bluetooth),
                    if (state.streamingEnabled) stringResource(connectionText(state.connection)) else stringResource(R.string.libre2_streaming_off),
                    if (state.connection == Libre2ConnectionState.STREAMING) AapsTheme.generalColors.bgInRange else null
                )
                state.lastPacketMinutesAgo?.let { InfoRow(stringResource(R.string.libre2_last_packet), minutesAgo(it)) }
            }
        }
        Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Nfc, contentDescription = null)
            Text(stringResource(R.string.libre2_scan), modifier = Modifier.padding(start = AapsSpacing.medium))
        }
        if (state.hasSensor) {
            OutlinedButton(onClick = onReconnect, enabled = state.streamingEnabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Bluetooth, contentDescription = null)
                Text(stringResource(R.string.libre2_reconnect), modifier = Modifier.padding(start = AapsSpacing.medium))
            }
        }
        OutlinedButton(onClick = onHistory, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.History, contentDescription = null)
            Text(stringResource(R.string.libre2_bg_history), modifier = Modifier.padding(start = AapsSpacing.medium))
        }
        OutlinedButton(onClick = onLog, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Filled.Article, contentDescription = null)
            Text(stringResource(R.string.libre2_log), modifier = Modifier.padding(start = AapsSpacing.medium))
        }
        if (state.hasSensor) {
            TextButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text(
                    stringResource(R.string.libre2_remove_sensor),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = AapsSpacing.medium)
                )
            }
        }
    }
}

/** Separate screen with the glucose values read from the sensor. */
@Composable
fun Libre2HistoryScreen(
    readings: List<Libre2ListItem>,
    formatDate: (Long) -> String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AapsSpacing.extraLarge)
    ) {
        if (readings.isEmpty()) {
            Text(stringResource(R.string.libre2_bg_history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Section(stringResource(R.string.libre2_section_values)) {
                readings.forEach {
                    InfoRow(
                        formatDate(it.time),
                        if (it.trend == TrendArrow.NONE) it.glucose else stringResource(R.string.libre2_value_with_trend, it.glucose, it.trend.symbol)
                    )
                }
            }
        }
    }
}

@Composable
private fun GlucoseHeader(state: Libre2UiState) {
    val colors = AapsTheme.generalColors
    val color = when (state.bgLevel) {
        Libre2BgLevel.NONE     -> MaterialTheme.colorScheme.onSurfaceVariant
        Libre2BgLevel.LOW      -> colors.bgLow
        Libre2BgLevel.HIGH     -> colors.bgHigh
        Libre2BgLevel.IN_RANGE -> colors.bgInRange
    }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.glucose != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state.glucose, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = color)
                if (state.trend != TrendArrow.NONE) {
                    Text(
                        state.trend.symbol,
                        style = MaterialTheme.typography.displaySmall,
                        color = color,
                        modifier = Modifier.padding(start = AapsSpacing.medium)
                    )
                }
            }
        } else {
            Text(
                stringResource(R.string.libre2_header_no_value),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.minutesAgo?.let {
            Text(minutesAgo(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.hasSensor) StatusChip(stringResource(phaseText(state.phase)), phaseColor(state.phase) ?: MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun StatusChip(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.15f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.padding(top = AapsSpacing.medium)
    ) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = AapsSpacing.large, vertical = AapsSpacing.small)
        )
    }
}

@Composable
private fun EmptyState() {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(modifier = Modifier.padding(AapsSpacing.extraLarge), verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
            Text(stringResource(R.string.libre2_no_sensor_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.libre2_no_sensor_text), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.libre2_only_one_app), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            // Not upper-cased in code: that is wrong for some languages (Turkish i, German ß). The title is used as written.
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = AapsSpacing.large, bottom = AapsSpacing.small)
        )
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.small)) { content() }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color? = null) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = AapsSpacing.large),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = valueColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = AapsSpacing.medium)
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun minutesAgo(minutes: Long): String =
    if (minutes < 1) stringResource(R.string.libre2_now) else stringResource(R.string.libre2_minutes_ago, minutes.toInt())

@Composable
private fun duration(minutes: Long): String =
    if (minutes >= 24 * 60) stringResource(R.string.libre2_days_hours, (minutes / (24 * 60)).toInt(), ((minutes / 60) % 24).toInt())
    else stringResource(R.string.libre2_hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())

@Composable
private fun phaseColor(phase: Libre2Phase): Color? = when (phase) {
    Libre2Phase.ACTIVE       -> AapsTheme.generalColors.bgInRange
    Libre2Phase.WARMING_UP   -> AapsTheme.generalColors.bgHigh
    Libre2Phase.SIGNAL_ERROR,
    Libre2Phase.ENDED,
    Libre2Phase.FAILED       -> MaterialTheme.colorScheme.error
    else                   -> null
}

private fun phaseText(phase: Libre2Phase): Int = when (phase) {
    Libre2Phase.NOT_STARTED  -> R.string.libre2_phase_not_started
    Libre2Phase.WARMING_UP   -> R.string.libre2_phase_warmup
    Libre2Phase.ACTIVE       -> R.string.libre2_phase_active
    Libre2Phase.SIGNAL_ERROR -> R.string.libre2_phase_signal_error
    Libre2Phase.ENDED        -> R.string.libre2_phase_ended
    Libre2Phase.FAILED       -> R.string.libre2_phase_failed
    Libre2Phase.NONE         -> R.string.libre2_phase_unknown
}

// The security generation does not tell the product: many Libre 2 Plus sensors use gen 1. The wear time does.
// A Libre 1 (generation 0) is never stored: the NFC scan refuses it.
private fun typeText(wearMinutes: Int): Int =
    if (wearMinutes > LIBRE2_WEAR_MINUTES) R.string.libre2_type_libre2plus else R.string.libre2_type_libre2

private const val LIBRE2_WEAR_MINUTES = 14 * 24 * 60

private fun connectionText(state: Libre2ConnectionState): Int = when (state) {
    Libre2ConnectionState.IDLE           -> R.string.libre2_state_idle
    Libre2ConnectionState.SCANNING       -> R.string.libre2_state_scanning
    Libre2ConnectionState.CONNECTING     -> R.string.libre2_state_connecting
    Libre2ConnectionState.AUTHENTICATING -> R.string.libre2_state_authenticating
    Libre2ConnectionState.STREAMING      -> R.string.libre2_state_streaming
    Libre2ConnectionState.WAITING        -> R.string.libre2_state_waiting
}

@Preview(showBackground = true)
@Composable
private fun Libre2ScreenPreview() {
    MaterialTheme {
        Libre2Screen(
            state = Libre2UiState(
                hasSensor = true, serial = "0M0123ABCD", wearMinutes = 15 * 24 * 60, phase = Libre2Phase.ACTIVE, streamingEnabled = true,
                glucose = "112 mg/dl", bgLevel = Libre2BgLevel.IN_RANGE, trend = TrendArrow.FLAT, minutesAgo = 0, sensorStart = 0,
                ageMinutes = 4 * 24 * 60L, remainingMinutes = 11 * 24 * 60L, connection = Libre2ConnectionState.STREAMING, lastPacketMinutesAgo = 0
            ),
            formatDate = { "01.01.2026 10:00" }, onHistory = {}, onLog = {}, onScan = {}, onReconnect = {}, onRemove = {}
        )
    }
}
