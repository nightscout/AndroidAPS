package app.aaps.pump.danar

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switches for the emulated pumps of the three DanaR drivers. */
enum class DanaROptions(override val filename: String) : ExternalOption {
    EMULATE_DANA_R("emulate_dana_r"),
    EMULATE_DANA_R_KOREAN("emulate_dana_r_korean"),
    EMULATE_DANA_R_V2("emulate_dana_r_v2");

    override val isPumpEmulator get() = true
}
