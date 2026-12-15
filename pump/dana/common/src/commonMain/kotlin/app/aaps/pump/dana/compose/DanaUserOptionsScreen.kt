package app.aaps.pump.dana.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.NumberInputRow
import app.aaps.core.ui.compose.bottomBarSafeArea
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.dana.DanaStrings

@Composable
fun DanaUserOptionsScreen(
    viewModel: DanaUserOptionsViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    DanaUserOptionsContent(
        state = state,
        onTimeFormatChange = viewModel::updateTimeFormat,
        onButtonScrollChange = viewModel::updateButtonScroll,
        onBeepChange = viewModel::updateBeepOnPress,
        onAlarmModeChange = viewModel::updateAlarmMode,
        onScreenTimeoutChange = viewModel::updateScreenTimeout,
        onBacklightChange = viewModel::updateBacklight,
        onGlucoseUnitChange = viewModel::updateGlucoseUnit,
        onShutdownHourChange = viewModel::updateShutdownHour,
        onLowReservoirChange = viewModel::updateLowReservoir,
        onAutoLockChange = viewModel::updateAutoLock,
        onSave = viewModel::save
    )
}

/**
 * @see DanaUserOptionsPreview
 */
@Composable
internal fun DanaUserOptionsContent(
    state: UserOptionsUiState,
    onTimeFormatChange: (Boolean) -> Unit = {},
    onButtonScrollChange: (Boolean) -> Unit = {},
    onBeepChange: (Boolean) -> Unit = {},
    onAlarmModeChange: (Int) -> Unit = {},
    onScreenTimeoutChange: (Double) -> Unit = {},
    onBacklightChange: (Double) -> Unit = {},
    onGlucoseUnitChange: (Boolean) -> Unit = {},
    onShutdownHourChange: (Double) -> Unit = {},
    onLowReservoirChange: (Double) -> Unit = {},
    onAutoLockChange: (Boolean) -> Unit = {},
    onSave: () -> Unit = {}
) {
    val focusManager = LocalFocusManager.current
    Scaffold(
        bottomBar = {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onSave()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .bottomBarSafeArea()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(DanaStrings.danar_save_user_options))
            }
        }
    ) { paddingValues ->
        val itemModifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 8.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // Time format
                    SwitchRow(
                        label = stringResource(DanaStrings.danar_time_display),
                        summary = if (state.timeFormat24h) stringResource(DanaStrings.time_format_24h) else stringResource(DanaStrings.time_format_12h),
                        checked = state.timeFormat24h,
                        onCheckedChange = onTimeFormatChange,
                        modifier = itemModifier
                    )

                    // Button scroll
                    SwitchRow(
                        label = stringResource(DanaStrings.danar_button_scroll),
                        summary = if (state.buttonScroll) stringResource(DanaStrings.option_on) else stringResource(DanaStrings.option_off),
                        checked = state.buttonScroll,
                        onCheckedChange = onButtonScrollChange,
                        modifier = itemModifier
                    )

                    // Auto lock (Dana-i2 only)
                    if (state.showAutoLock)
                        SwitchRow(
                            label = stringResource(DanaStrings.danai2_auto_lock),
                            summary = if (state.autoLock) stringResource(DanaStrings.option_on) else stringResource(DanaStrings.option_off),
                            checked = state.autoLock,
                            onCheckedChange = onAutoLockChange,
                            modifier = itemModifier
                        )

                    // Beep on press
                    SwitchRow(
                        label = stringResource(DanaStrings.danar_beep),
                        summary = if (state.beepOnPress) stringResource(DanaStrings.option_on) else stringResource(DanaStrings.option_off),
                        checked = state.beepOnPress,
                        onCheckedChange = onBeepChange,
                        modifier = itemModifier
                    )

                    // Alarm mode
                    Column(modifier = itemModifier) {
                        Text(
                            text = stringResource(CoreUiStrings.alarm),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        Column(modifier = Modifier.selectableGroup()) {
                            AlarmRadioOption(
                                label = stringResource(DanaStrings.danar_pump_alarm_sound),
                                selected = state.alarmMode == 1,
                                onClick = { onAlarmModeChange(1) }
                            )
                            AlarmRadioOption(
                                label = stringResource(DanaStrings.danar_pump_alarm_vibrate),
                                selected = state.alarmMode == 2,
                                onClick = { onAlarmModeChange(2) }
                            )
                            AlarmRadioOption(
                                label = stringResource(DanaStrings.danar_pump_alarm_both),
                                selected = state.alarmMode == 3,
                                onClick = { onAlarmModeChange(3) }
                            )
                        }
                    }

                    // Screen timeout
                    NumberInputRow(
                        labelRef = DanaStrings.danar_screen_timeout,
                        value = state.screenTimeout.toDouble(),
                        onValueChange = onScreenTimeoutChange,
                        valueRange = 5.0..240.0,
                        step = 5.0,
                        formatAsInt = true,
                        unitLabel = CoreUiStrings.units_sec,
                        modifier = itemModifier
                    )

                    // Backlight
                    NumberInputRow(
                        labelRef = DanaStrings.danar_backlight,
                        value = state.backlight.toDouble(),
                        onValueChange = onBacklightChange,
                        valueRange = state.minBacklight.toDouble()..60.0,
                        step = 1.0,
                        formatAsInt = true,
                        unitLabel = CoreUiStrings.units_sec,
                        modifier = itemModifier
                    )

                    // Glucose units
                    SwitchRow(
                        label = stringResource(DanaStrings.danar_glucose_units),
                        summary = if (state.glucoseUnitMmol) "mmol/L" else "mg/dL",
                        checked = state.glucoseUnitMmol,
                        onCheckedChange = onGlucoseUnitChange,
                        modifier = itemModifier
                    )

                    // Shutdown hour
                    NumberInputRow(
                        labelRef = DanaStrings.danar_shutdown,
                        value = state.shutdownHour.toDouble(),
                        onValueChange = onShutdownHourChange,
                        valueRange = 0.0..24.0,
                        step = 1.0,
                        formatAsInt = true,
                        unitLabel = CoreUiStrings.units_hours,
                        modifier = itemModifier
                    )

                    // Low reservoir
                    NumberInputRow(
                        labelRef = DanaStrings.danar_low_reservoir,
                        value = state.lowReservoir.toDouble(),
                        onValueChange = onLowReservoirChange,
                        valueRange = 10.0..50.0,
                        step = 10.0,
                        formatAsInt = true,
                        unitLabel = TextRef.Literal("U"),
                        modifier = itemModifier
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    // One switch for a screen reader, named by its label (the Switch alone read "On, switch"),
    // the same way AlarmRadioOption below is one radio button.
    Row(
        modifier = modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            Text(text = summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun AlarmRadioOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}
