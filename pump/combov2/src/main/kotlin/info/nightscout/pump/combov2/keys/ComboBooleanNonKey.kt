package info.nightscout.pump.combov2.keys

import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey

enum class ComboBooleanNonKey(
    override val key: String,
    override val defaultValue: Boolean,
) : BooleanNonPreferenceKey {

    AuthenticatedConnection("combov2-authenticated-connection", false),
}
