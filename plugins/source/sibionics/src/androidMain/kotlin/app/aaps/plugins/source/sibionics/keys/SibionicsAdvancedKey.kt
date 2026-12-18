package app.aaps.plugins.source.sibionics.keys

import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.sibionics.R
import app.aaps.plugins.source.sibionics.SibionicsAlgorithmSelection
import app.aaps.plugins.source.sibionics.SibionicsCustomAlgorithmModel

/** Advanced driver settings: STOCK is the default; calibrated modes must not stack with AAPS linear calibration. */
enum class SibionicsAdvancedKey(
    override val key: String,
    override val defaultValue: String,
    override val title: TextRef,
    override val isPassword: Boolean = false,
    override val isPin: Boolean = false,
    override val entries: Map<String, TextRef> = emptyMap(),
    override val summary: TextRef? = null,
) : StringPreferenceKey {

    AlgorithmModel(
        "sibionics_algorithm_model",
        SibionicsCustomAlgorithmModel.STOCK.storageBase.toString(),
        TextRef.AndroidRes(R.string.sibionics_algorithm_model),
        entries = mapOf(
            SibionicsCustomAlgorithmModel.STOCK.storageBase.toString() to TextRef.AndroidRes(R.string.sibionics_model_stock),
            SibionicsCustomAlgorithmModel.STATE_MODEL.storageBase.toString() to TextRef.AndroidRes(R.string.sibionics_model_state),
            SibionicsCustomAlgorithmModel.BALANCED_TRACKER.storageBase.toString() to TextRef.AndroidRes(R.string.sibionics_model_balanced),
            SibionicsCustomAlgorithmModel.RESPONSIVE_ESTIMATOR.storageBase.toString() to TextRef.AndroidRes(R.string.sibionics_model_responsive),
            SibionicsCustomAlgorithmModel.ADAPTIVE_V2.storageBase.toString() to TextRef.AndroidRes(R.string.sibionics_model_adaptive_v2),
        ),
        summary = TextRef.AndroidRes(R.string.sibionics_algorithm_model_summary),
    ),

    /** Superseded by [AlgorithmModel] + [SibionicsAdvancedBooleanKey.SensorCalibration]; read for migration only. */
    AlgorithmSelection(
        "sibionics_algorithm_selection",
        SibionicsAlgorithmSelection.STOCK.storageId.toString(),
        TextRef.AndroidRes(R.string.sibionics_algorithm_selection),
        entries = SibionicsAlgorithmSelection.entries.associate { it.storageId.toString() to TextRef.Literal(it.name) },
        summary = TextRef.AndroidRes(R.string.sibionics_algorithm_selection_summary),
    ),

    /** Superseded by [SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled] + [SibionicsAdvancedDoubleKey.SensitivityValue]; read for migration only. */
    SensitivityOverride(
        "sibionics_sensitivity_override",
        "",
        TextRef.AndroidRes(R.string.sibionics_sensitivity_override),
    ),
    AutoResetDays(
        "sibionics_auto_reset_days",
        "22",
        TextRef.AndroidRes(R.string.sibionics_auto_reset_days),
        entries = mapOf(
            "22" to TextRef.AndroidRes(R.string.sibionics_auto_reset_22),
            "300" to TextRef.AndroidRes(R.string.sibionics_auto_reset_off),
        ),
        summary = TextRef.AndroidRes(R.string.sibionics_auto_reset_summary),
    ),
}
