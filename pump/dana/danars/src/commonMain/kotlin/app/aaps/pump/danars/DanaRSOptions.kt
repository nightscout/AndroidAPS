package app.aaps.pump.danars

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switches for the emulated Dana RS and Dana-i, one for each kind of encryption. */
enum class DanaRSOptions(override val filename: String) : ExternalOption {
    EMULATE_DANA_RS_V1("emulate_dana_rs_v1"),
    EMULATE_DANA_RS_V3("emulate_dana_rs_v3"),
    EMULATE_DANA_BLE5("emulate_dana_ble5"),

    /** A test fault: the emulated pump refuses every "set temp basal" command. */
    EMULATE_DANA_RS_REJECT_TBR("emulate_dana_rs_reject_tbr");

    override val isPumpEmulator get() = true
}
