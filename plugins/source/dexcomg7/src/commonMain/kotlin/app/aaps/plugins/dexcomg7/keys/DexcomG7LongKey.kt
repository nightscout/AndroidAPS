package app.aaps.plugins.dexcomg7.keys

import app.aaps.core.keys.interfaces.LongNonPreferenceKey

/** The times of the Dexcom G7 / ONE+ source. The keys are stored settings, so they keep the name from before the driver was renamed to G7. */
enum class DexcomG7LongKey(
    override val key: String,
    override val defaultValue: Long,
    override val exportable: Boolean = true
) : LongNonPreferenceKey {

    /**
     * Time of the last `SENSOR_CHANGE` this plugin wrote itself, 0 when none.
     *
     * The database does not record who wrote a therapy event. When the sensor later reports its own
     * start, the plugin moves its event; this says which event is its own, so a sensor change logged
     * by hand or synced from Nightscout is never removed. Not exported: it describes this phone's
     * database.
     */
    OwnSensorChangeAt("dexcom_oneplus_own_sensor_change_at", 0L, exportable = false),

    // The alerts of the sensor (`DexcomG7AlertRaiser`). Not exported: they are about this phone's sensor.

    /** When the failure the sensor has now was first seen, 0 when it has none. */
    SensorFailedSince("dexcom_oneplus_sensor_failed_since", 0L, exportable = false),

    /** Since when the sensor sends no usable value, 0 when it does. */
    SensorIssueSince("dexcom_oneplus_sensor_issue_since", 0L, exportable = false),

    /** The end of the sensor whose "ending soon" the user has answered. */
    EndingSoonAnsweredFor("dexcom_oneplus_ending_soon_answered_for", 0L, exportable = false),

    /** The start of the pre-soak sensor whose "ready" the user has answered. */
    PreSoakReadyAnsweredFor("dexcom_oneplus_pre_soak_ready_answered_for", 0L, exportable = false),
}
