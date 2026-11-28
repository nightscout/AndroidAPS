package app.aaps.plugins.eversense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.EversenseStrings
import app.aaps.plugins.eversense.packets.GlucoseAlarmThresholds
import kotlinx.coroutines.launch

@Composable
internal fun EversenseAlarmSettings(driver: EversenseDriver, onBack: () -> Unit) {
    val connection by driver.connectionState.collectAsStateWithLifecycle()
    val connected = connection == EversenseDriver.ConnectionState.READY
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<GlucoseAlarmThresholds?>(null) }
    var low by remember { mutableStateOf("") }
    var high by remember { mutableStateOf("") }
    var highEnabled by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<TextRef?>(null) }

    fun show(values: GlucoseAlarmThresholds?) {
        snapshot = values
        low = values?.low?.toString().orEmpty()
        high = values?.high?.toString().orEmpty()
        highEnabled = values?.highEnabled == true
    }

    LaunchedEffect(connected, retry) {
        if (!connected) {
            show(null)
            reading = false
            return@LaunchedEffect
        }
        reading = true
        message = null
        val values = driver.readAlarmThresholds()
        show(values)
        if (values == null) message = EversenseStrings.eversense_alarm_thresholds_read_failed
        reading = false
    }

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(EversenseStrings.eversense_alarm_thresholds)) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !saving) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(CoreUiStrings.close))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val current = snapshot
            when {
                !connected -> Text(stringResource(EversenseStrings.eversense_not_connected))
                reading    -> CircularProgressIndicator()
                current != null -> {
                    val requestedLow = low.toIntOrNull()
                    val requestedHigh = high.toIntOrNull()
                    val valid = requestedLow != null && requestedHigh != null && current.accepts(requestedLow, requestedHigh)
                    val changed = requestedLow != current.low || requestedHigh != current.high || highEnabled != current.highEnabled
                    val mgdl = stringResource(CoreUiStrings.units_mgdl)
                    ThresholdField(
                        EversenseStrings.eversense_alarm_threshold_low, low, current.lowRange, mgdl,
                        requestedLow != current.low && (requestedLow == null || requestedLow !in current.lowRange), !saving
                    ) { low = it; message = null }
                    ThresholdField(
                        EversenseStrings.eversense_alarm_threshold_high, high, current.highRange, mgdl,
                        requestedHigh != current.high && (requestedHigh == null || requestedHigh !in current.highRange), !saving
                    ) { high = it; message = null }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(EversenseStrings.eversense_alarm_high_enabled), modifier = Modifier.weight(1f))
                        Switch(
                            checked = highEnabled,
                            onCheckedChange = { highEnabled = it; message = null },
                            enabled = !saving
                        )
                    }
                    Button(
                        enabled = valid && changed && !saving,
                        onClick = {
                            if (requestedLow == null || requestedHigh == null) return@Button
                            val requestedHighEnabled = highEnabled
                            saving = true
                            message = null
                            scope.launch {
                                try {
                                    val result = driver.writeAlarmThresholds(current, requestedLow, requestedHigh, requestedHighEnabled)
                                    show(result)
                                    message = if (
                                        result != null && result.low == requestedLow && result.high == requestedHigh &&
                                        result.highEnabled == requestedHighEnabled
                                    )
                                        EversenseStrings.eversense_alarm_thresholds_saved
                                    else EversenseStrings.eversense_alarm_thresholds_write_failed
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    ) { Text(stringResource(CoreUiStrings.save)) }
                    if (saving) CircularProgressIndicator()
                }
            }
            message?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
            if (connected && !reading && current == null && !saving) {
                TextButton(onClick = { retry++ }) { Text(stringResource(CoreUiStrings.retry)) }
            }
        }
    }
}

@Composable
private fun ThresholdField(
    label: TextRef,
    value: String,
    range: IntRange,
    unit: String,
    invalid: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { text -> if (text.length <= 3 && text.all { it in '0'..'9' }) onValueChange(text) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        suffix = { Text(unit) },
        supportingText = if (range.isEmpty()) null else {
            { Text("${range.first}–${range.last} $unit") }
        },
        isError = invalid,
        enabled = enabled && !range.isEmpty(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}
