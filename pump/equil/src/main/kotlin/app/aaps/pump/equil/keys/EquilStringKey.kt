package app.aaps.pump.equil.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class EquilStringKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    Device("key_equil_devices", ""),
    Password("key_equil_password", ""),
    PairPassword("key_equil_pair_password", ""),
    State("key_equil_state1", ""),
    EmulatorDeviceName("key_equil_emulator_device_name", "", exportable = false),

    /**
     * When the low battery and low reservoir levels were first reached, see `EquilAlerts`: the same occurrence is raised
     * again after an app restart, so a silence the user gave holds. Not exported: it belongs to this phone and this pump.
     */
    AlertsRaisedAt("key_equil_alerts_raised_at", "", exportable = false),
}
