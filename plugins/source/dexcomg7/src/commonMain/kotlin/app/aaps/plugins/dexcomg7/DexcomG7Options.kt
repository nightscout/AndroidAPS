package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Dexcom G7 sensors, which this driver then uses instead of the Bluetooth of the phone. */
enum class DexcomG7Options(override val filename: String) : ExternalOption {
    EMULATE_DEXCOM_G7("emulate_dexcom_g7")
}
