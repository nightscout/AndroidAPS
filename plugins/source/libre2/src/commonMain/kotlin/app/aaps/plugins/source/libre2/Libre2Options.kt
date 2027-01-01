package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.configuration.ExternalOption

/** The switches of the Libre 2 driver. */
enum class Libre2Options(override val filename: String) : ExternalOption {
    /** An emulated sensor instead of NFC, Bluetooth and the decoding. */
    EMULATE_LIBRE2("emulate_libre2"),

    /** The driver records the bytes of the real sensor to a file in the app's private storage, for tests. */
    RECORD_LIBRE2("record_libre2")
}
