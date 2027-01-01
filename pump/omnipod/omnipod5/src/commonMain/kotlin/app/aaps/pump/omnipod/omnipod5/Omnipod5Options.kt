package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Omnipod 5 pod. */
enum class Omnipod5Options(override val filename: String) : ExternalOption {
    EMULATE_OMNIPOD_5("emulate_omnipod_5");

    override val isPumpEmulator get() = true
}
