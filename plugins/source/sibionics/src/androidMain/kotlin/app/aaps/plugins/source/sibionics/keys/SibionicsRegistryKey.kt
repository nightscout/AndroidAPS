package app.aaps.plugins.source.sibionics.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

/**
 * Single exported snapshot key for the whole Sibionics registry.
 *
 * The JugglucoNG original scattered ~25 keys per sensor across SharedPreferences. Keeping one
 * atomic snapshot in AAPS Preferences avoids partially-written sensor state (an algorithm
 * checkpoint with a mismatched last index is a real risk on process death), and still travels with
 * ordinary preference export/import. The semantics of every field are preserved.
 */
enum class SibionicsRegistryKey(
    override val key: String,
    override val defaultValue: String = "",
    override val exportable: Boolean = true,
) : StringNonPreferenceKey {

    State("sibionics_registry_state_v1"),
}
