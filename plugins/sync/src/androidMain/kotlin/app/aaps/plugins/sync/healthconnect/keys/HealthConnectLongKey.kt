package app.aaps.plugins.sync.healthconnect.keys

import app.aaps.core.keys.interfaces.LongNonPreferenceKey

/**
 * How far THIS phone has written to its own Health Connect, so nothing here is exported, as in `XdripLongKey`.
 */
enum class HealthConnectLongKey(
    override val key: String,
    override val defaultValue: Long,
    override val exportable: Boolean = false
) : LongNonPreferenceKey {

    /** When the user turned the plugin on. Older values are not written. 0 while it is off. */
    StartedAt("health_connect_started_at", 0L),
    GlucoseValueLastSyncedId("health_connect_glucose_value_last_sync", 0L),
}
