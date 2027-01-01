package app.aaps.pump.omnipod.dash

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Omnipod Dash pod. */
enum class OmnipodDashOptions(override val filename: String) : ExternalOption {
    EMULATE_OMNIPOD_DASH("emulate_omnipod_dash");

    override val isPumpEmulator get() = true
}
