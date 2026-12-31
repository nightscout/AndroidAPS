package app.aaps.plugins.eversense

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Eversense transmitter, which this driver then uses instead of the Bluetooth of the phone. */
enum class EversenseOptions(override val filename: String) : ExternalOption {
    EMULATE_EVERSENSE("emulate_eversense")
}
