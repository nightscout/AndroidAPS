package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.core.keys.interfaces.StringComposedNonPreferenceKey

/** What the driver knows of its sensors, on a platform that has no private files for it (iOS). See [G7SensorPrefsAsJson]. */
enum class G7SensorStateKey(
    override val key: String,
    override val format: String,
    override val defaultValue: String
) : StringComposedNonPreferenceKey {

    /** One [G7SensorPrefs] file. %s = its name */
    File("dexcom_g7_state_", "%s", "{}");

    /** It holds the pairing code and the key of the sensor, which must not leave the phone. */
    override val exportable = false
}
