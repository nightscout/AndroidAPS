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
    Documentation("eversense_documentation", EversenseStrings.eversense_documentation_open, PreferenceType.URL);

    override val urlRef = TextRef.Literal("https://github.com/BernhardRo/AndroidAPS/blob/dev_eversense/plugins/source/eversense/README.md")
}
