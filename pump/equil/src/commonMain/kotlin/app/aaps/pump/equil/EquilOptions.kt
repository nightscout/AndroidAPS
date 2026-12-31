package app.aaps.pump.equil

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Equil. */
enum class EquilOptions(override val filename: String) : ExternalOption {
    EMULATE_EQUIL("emulate_equil");

    override val isPumpEmulator get() = true
}
