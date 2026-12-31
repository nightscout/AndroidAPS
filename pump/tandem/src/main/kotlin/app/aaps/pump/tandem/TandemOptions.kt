package app.aaps.pump.tandem

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Tandem Mobi. */
enum class TandemOptions(override val filename: String) : ExternalOption {
    EMULATE_TANDEM("emulate_tandem");

    override val isPumpEmulator get() = true
}
