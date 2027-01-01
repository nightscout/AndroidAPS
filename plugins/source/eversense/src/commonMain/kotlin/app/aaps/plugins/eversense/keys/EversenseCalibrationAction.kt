package app.aaps.plugins.eversense.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.plugins.eversense.EversenseStrings

internal enum class EversenseCalibrationAction : IntentPreferenceKey {
    Calibrate;

    override val key = "eversense_calibrate_transmitter"
    override val title = EversenseStrings.eversense_calibration_action
    override val preferenceType = PreferenceType.CLICK
}
