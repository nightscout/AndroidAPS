package app.aaps.plugins.source.sibionics

import android.content.Intent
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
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
        val context = LocalContext.current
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
                if (plugin.sensorBatteryLevel >= 0) {
                    Text(
                        stringResource(R.string.sibionics_battery_level, plugin.sensorBatteryLevel),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(context, SibionicsSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ) { Text(stringResource(R.string.sibionics_scan)) }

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
