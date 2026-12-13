package app.aaps.pump.equil.keys

import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey

enum class EquilBooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
) : BooleanNonPreferenceKey {

    BasalSet("key_equil_basal_set", false),
}
