package app.aaps.pump.dana.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class DanaStringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    RName("danar_bt_name", ""),
    RsName("danars_name", ""),
    MacAddress("danars_address", ""),
    Password("danars_password", ""),
    EmulatorDeviceName("danars_emulator_device_name", "", exportable = false),
    /** The bolus a DanaR or a Korean DanaR is giving, see `BolusInProgress`. Not exported: it belongs to this phone's run. */
    BolusInProgress("danar_bolus_in_progress", "", exportable = false),
    /**
     * When the pump states that are alerts started (bolus block, a large time difference, the daily limit near), see
     * `DanaAlerts`: the same occurrence is raised again after an app restart, so a silence the user gave holds. Not
     * exported: it belongs to this phone and this pump.
     */
    AlertsRaisedAt("dana_alerts_raised_at", "", exportable = false),
}
