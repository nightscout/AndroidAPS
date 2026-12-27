package app.aaps.plugins.source.sibionics.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.sibionics.R

/** Switches that shape the ported algorithm selection without exposing the storage bitmask. */
enum class SibionicsAdvancedBooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
) : BooleanPreferenceKey {

    SensorCalibration(
        "sibionics_sensor_calibration",
        false,
        TextRef.AndroidRes(R.string.sibionics_sensor_calibration),
        TextRef.AndroidRes(R.string.sibionics_sensor_calibration_summary),
    ),
    SensitivityOverrideEnabled(
        "sibionics_sensitivity_override_enabled",
        false,
        TextRef.AndroidRes(R.string.sibionics_sensitivity_override_title),
        TextRef.AndroidRes(R.string.sibionics_sensitivity_override_summary),
    ),
}
