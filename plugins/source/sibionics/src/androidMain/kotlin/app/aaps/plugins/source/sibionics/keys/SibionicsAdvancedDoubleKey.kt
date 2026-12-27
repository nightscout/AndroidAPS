package app.aaps.plugins.source.sibionics.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.UnitType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.DoublePreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.sibionics.R

/** Numeric advanced settings. A min/max range makes the shared preference renderer show a slider. */
enum class SibionicsAdvancedDoubleKey(
    override val key: String,
    override val defaultValue: Double,
    override val min: Double,
    override val max: Double,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val preferenceType: PreferenceType = PreferenceType.TEXT_FIELD,
    override val calculatedBySM: Boolean = false,
    override val dependency: BooleanPreferenceKey? = null,
    override val unitType: UnitType = UnitType.NONE,
) : DoublePreferenceKey {

    SensitivityValue(
        "sibionics_sensitivity_value",
        1.6,
        0.8,
        2.5,
        TextRef.AndroidRes(R.string.sibionics_sensitivity_value),
        summary = TextRef.AndroidRes(R.string.sibionics_sensitivity_value_summary),
        dependency = SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled,
        unitType = UnitType.DOUBLE_2,
    ),
}
