package app.aaps.pump.carelevo

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switches for the emulated Carelevo patch and its faults. */
enum class CarelevoOptions(override val filename: String) : ExternalOption {
    EMULATE_CARELEVO("emulate_carelevo"),

    /** Critical tier: the driver resolves these to a WARNING-severity cause and auto-discards the patch. */
    EMULATE_CARELEVO_LOW_BATTERY("emulate_carelevo_low_battery"),
    EMULATE_CARELEVO_OCCLUSION("emulate_carelevo_occlusion"),

    /** Advisory tier: resolves to the ALERT-severity cause of the same condition, a plain user-clearable alarm. */
    EMULATE_CARELEVO_LOW_BATTERY_ALERT("emulate_carelevo_low_battery_alert"),
    EMULATE_CARELEVO_INVALID_TEMPERATURE("emulate_carelevo_invalid_temperature");

    override val isPumpEmulator get() = true
}
