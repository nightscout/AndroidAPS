package app.aaps.ui.compose.overview.statusLights

import androidx.compose.runtime.Immutable

/**
 * UI state for Overview status section (sensor/insulin/cannula/battery).
 *
 * [warmUpStatus] and [secondSensorStatus] only exist while a CGM source reports a warm-up, or a
 * second sensor that warms up next to the one in use. Both stay null for every other source, so the
 * section looks exactly as before. [warmUpStatus] is the row for the state of the sensor in use: it
 * also shows a sensor that sends no usable value ("Sensor issue"), which is never a warm-up.
 *
 * @param canPromoteSecondSensor the user can switch the loop to the second sensor, so its row offers it, see
 *   [StatusViewModel.canPromoteSecondSensor].
 */
@Immutable
data class StatusUiState(
    val sensorStatus: StatusItem? = null,
    val warmUpStatus: StatusItem? = null,
    val secondSensorStatus: StatusItem? = null,
    val canPromoteSecondSensor: Boolean = false,
    val insulinStatus: StatusItem? = null,
    val cannulaStatus: StatusItem? = null,
    val batteryStatus: StatusItem? = null,
    val showFill: Boolean = false,
    val showPatchChange: Boolean = false,
    val showPumpBatteryChange: Boolean = false,
    val isPatchPump: Boolean = false
)