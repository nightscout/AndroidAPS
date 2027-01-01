package app.aaps.pump.medtrum

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switch for the emulated Medtrum patch. */
enum class MedtrumOptions(override val filename: String) : ExternalOption {
    EMULATE_MEDTRUM("emulate_medtrum");

    override val isPumpEmulator get() = true
}
