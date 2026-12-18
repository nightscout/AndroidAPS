package app.aaps.plugins.source.sibionics

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import java.util.Locale

/**
 * Plugin screen: the paired sensor, pairing entry point and the two advanced settings that change
 * emitted values. Algorithm and sensitivity live here (not in the generic preference screen) so a
 * model can be described in words and a sensitivity changed with a slider instead of a bitmask and
 * a free-text field. Both apply immediately: the driver restarts with a fresh algorithm state that
 * is rebuilt from the source journal.
 */
internal class SibionicsPluginComposeContent(private val plugin: SibionicsPlugin) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?,
    ) {
        var pairing by rememberSaveable { mutableStateOf(false) }
        var askToPair by rememberSaveable { mutableStateOf(false) }
        if (pairing) {
            // The sensor is let go for as long as the wizard is on screen, however it is left.
            // A finished pairing has already started the driver, so resume does nothing then.
            DisposableEffect(Unit) {
                plugin.pauseForPairing()
                onDispose { plugin.resumeAfterPairing() }
            }
            SibionicsPairWizard(
                onPair = { request ->
                    SibionicsPairingRequest.submit(request)
                    pairing = false
                },
                onLeave = { pairing = false },
            )
            return
        }
        // Hoisted: a slider drag recomposes this content per frame, and reading the registry
        // snapshot (a decoded preference blob) on every frame is needless work.
        val record = remember { plugin.activeRecord() }

        var model by remember(record?.sensorId) { mutableStateOf(plugin.currentModel()) }
        var calibrated by remember(record?.sensorId) { mutableStateOf(plugin.sensorCalibration()) }
        var override by remember(record?.sensorId) { mutableStateOf(plugin.currentSensitivityOverride() != null) }
        var sensitivity by remember(record?.sensorId) {
            mutableStateOf(plugin.currentSensitivityOverride() ?: plugin.autoSensitivity() ?: DEFAULT_SENSITIVITY)
        }
        val autoSensitivity = remember(record?.sensorId) { plugin.autoSensitivity() }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.sibionics_setup_title), style = MaterialTheme.typography.titleMedium)
            if (record == null) {
                Text(stringResource(R.string.sibionics_no_sensor), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(record.displayName, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${record.variant.displayLabel} · ${record.address}",
                    style = MaterialTheme.typography.bodySmall,
                )
                val linkState by plugin.linkState.collectAsStateWithLifecycle()
                val lastReadingMs by plugin.lastReadingMs.collectAsStateWithLifecycle()
                LinkStateLines(linkState, lastReadingMs)
                // Read again on every new state: the sensor reports its start during the first connection.
                SensorLifeLines(remember(record.sensorId, linkState, lastReadingMs) { plugin.sensorLife() })
                if (plugin.sensorBatteryLevel >= 0) {
                    Text(
                        stringResource(R.string.sibionics_battery_level, plugin.sensorBatteryLevel),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = { if (record == null) pairing = true else askToPair = true },
            ) { Text(stringResource(if (record == null) R.string.sibionics_pair_sensor else R.string.sibionics_pair_new_sensor)) }

            if (askToPair) {
                OkCancelDialog(
                    title = stringResource(R.string.sibionics_pair_new_sensor),
                    message = stringResource(R.string.sibionics_pair_new_sensor_message),
                    onConfirm = {
                        askToPair = false
                        pairing = true
                    },
                    onDismiss = { askToPair = false },
                )
            }

            Text(stringResource(R.string.sibionics_algorithm_section), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.sibionics_algorithm_model_summary), style = MaterialTheme.typography.bodySmall)
            SibionicsCustomAlgorithmModel.entries.forEach { candidate ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = model == candidate, onClick = {
                            model = candidate
                            plugin.setAlgorithm(model, calibrated)
                        }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = model == candidate,
                        onClick = {
                            model = candidate
                            plugin.setAlgorithm(model, calibrated)
                        },
                    )
                    Text(modelLabel(candidate), style = MaterialTheme.typography.bodyMedium)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.sibionics_sensor_calibration), style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = calibrated,
                    onCheckedChange = {
                        calibrated = it
                        plugin.setAlgorithm(model, it)
                    },
                )
            }
            Text(stringResource(R.string.sibionics_sensor_calibration_summary), style = MaterialTheme.typography.bodySmall)

            Text(stringResource(R.string.sibionics_sensitivity_section), style = MaterialTheme.typography.titleMedium)
            if (autoSensitivity != null) {
                Text(
                    stringResource(R.string.sibionics_sensitivity_auto, formatSensitivity(autoSensitivity)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.sibionics_sensitivity_override_title), style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = override,
                    onCheckedChange = { enabled ->
                        override = enabled
                        if (enabled) {
                            sensitivity = autoSensitivity ?: sensitivity
                            plugin.setSensitivityOverride(sensitivity)
                        } else {
                            plugin.setSensitivityOverride(null)
                        }
                    },
                )
            }
            if (override) {
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    valueRange = 0.8f..2.5f,
                    steps = 33,
                    onValueChangeFinished = { plugin.setSensitivityOverride(sensitivity) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatSensitivity(sensitivity), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        override = false
                        plugin.setSensitivityOverride(null)
                    }) { Text(stringResource(R.string.sibionics_sensitivity_use_auto)) }
                }
            }
            Text(stringResource(R.string.sibionics_sensitivity_override_summary), style = MaterialTheme.typography.bodySmall)
        }
    }

    /** What the driver does with the sensor now, and when the last reading came. */
    @Composable
    private fun LinkStateLines(state: SibionicsLinkState, lastReadingMs: Long) {
        val failed = state == SibionicsLinkState.SIGN_IN_FAILED
        Text(
            stringResource(
                when (state) {
                    SibionicsLinkState.STOPPED         -> R.string.sibionics_state_stopped
                    SibionicsLinkState.CONNECTING      -> R.string.sibionics_state_connecting
                    SibionicsLinkState.SIGNING_IN      -> R.string.sibionics_state_signing_in
                    SibionicsLinkState.SIGNED_IN       -> R.string.sibionics_state_signed_in
                    SibionicsLinkState.REQUESTING_DATA -> R.string.sibionics_state_requesting_data
                    SibionicsLinkState.STREAMING       -> R.string.sibionics_state_streaming
                    SibionicsLinkState.RESETTING       -> R.string.sibionics_state_resetting
                    SibionicsLinkState.SIGN_IN_FAILED  -> R.string.sibionics_state_sign_in_failed
                    SibionicsLinkState.LOST            -> R.string.sibionics_state_lost
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        if (lastReadingMs > 0L) {
            Text(
                stringResource(R.string.sibionics_last_reading, dateAndTime(LocalContext.current, lastReadingMs)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    /** When the sensor started, when it ends and how long is left. */
    @Composable
    private fun SensorLifeLines(life: SibionicsSensorLife?) {
        if (life == null) {
            Text(stringResource(R.string.sibionics_start_unknown), style = MaterialTheme.typography.bodySmall)
            return
        }
        val context = LocalContext.current
        val now = System.currentTimeMillis()
        Text(stringResource(R.string.sibionics_started, dateAndTime(context, life.startMs)), style = MaterialTheme.typography.bodyMedium)
        val endMs = life.endMs
        if (endMs == null) {
            Text(stringResource(R.string.sibionics_end_unknown), style = MaterialTheme.typography.bodySmall)
            return
        }
        Text(stringResource(R.string.sibionics_works_until, dateAndTime(context, endMs)), style = MaterialTheme.typography.bodyMedium)
        if (life.isOver(now)) {
            Text(
                stringResource(R.string.sibionics_time_over),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            val days = life.daysLeft(now)
            val hours = life.hoursLeft(now)
            Text(
                if (days > 0) pluralStringResource(R.plurals.sibionics_days_left, days, days)
                else pluralStringResource(R.plurals.sibionics_hours_left, hours, hours),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    private fun dateAndTime(context: Context, timeMs: Long): String =
        DateUtils.formatDateTime(context, timeMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)

    @Composable
    private fun modelLabel(model: SibionicsCustomAlgorithmModel): String = when (model) {
        SibionicsCustomAlgorithmModel.STOCK -> stringResource(R.string.sibionics_model_stock)
        SibionicsCustomAlgorithmModel.STATE_MODEL -> stringResource(R.string.sibionics_model_state)
        SibionicsCustomAlgorithmModel.BALANCED_TRACKER -> stringResource(R.string.sibionics_model_balanced)
        SibionicsCustomAlgorithmModel.RESPONSIVE_ESTIMATOR -> stringResource(R.string.sibionics_model_responsive)
        SibionicsCustomAlgorithmModel.ADAPTIVE_V2 -> stringResource(R.string.sibionics_model_adaptive_v2)
    }

    private fun formatSensitivity(value: Float): String = String.format(Locale.getDefault(), "%.2f", value)

    private companion object {
        const val DEFAULT_SENSITIVITY = 1.6f
    }
}
