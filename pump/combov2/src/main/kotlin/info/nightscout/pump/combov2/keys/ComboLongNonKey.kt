package info.nightscout.pump.combov2.keys

import app.aaps.core.keys.interfaces.LongNonPreferenceKey

@Suppress("unused")
enum class ComboLongNonKey(
    override val key: String,
    override val defaultValue: Long,
    override val exportable: Boolean = true
) : LongNonPreferenceKey {

    TbrTimestamp("combov2-tbr-timestamp", 0),

    /**
     * When the pump was first seen with another basal profile than profile 1, or 0. See `ComboAlerts`. Not exported:
     * it belongs to this phone and this pump.
     */
    WrongBasalProfileSince("combov2_wrong_basal_profile_since", 0, exportable = false),
}