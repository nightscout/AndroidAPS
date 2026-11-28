package app.aaps.plugins.eversense.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.eversense.EversenseStrings

internal enum class EversenseIntentKey(
    override val key: String,
    override val title: TextRef,
    override val preferenceType: PreferenceType
) : IntentPreferenceKey {
    Account("eversense_dms_account", EversenseStrings.eversense_pair_account_title, PreferenceType.ACTIVITY),
    AlarmThresholds("eversense_alarm_thresholds", EversenseStrings.eversense_alarm_thresholds, PreferenceType.ACTIVITY),
    Documentation("eversense_documentation", EversenseStrings.eversense_documentation, PreferenceType.URL);

    override val urlRef get() = if (this == Documentation)
        TextRef.Literal("https://github.com/BernhardRo/AndroidAPS/blob/dev_eversense/plugins/source/eversense/README.md") else null
}
