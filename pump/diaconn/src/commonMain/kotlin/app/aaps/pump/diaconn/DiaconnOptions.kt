package app.aaps.pump.diaconn

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Diaconn G8. */
enum class DiaconnOptions(override val filename: String) : ExternalOption {
    EMULATE_DIACONN("emulate_diaconn");

    override val isPumpEmulator get() = true
}
