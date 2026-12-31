package app.aaps.core.interfaces.configuration

/**
 * A switch that the user turns on with an empty file in the AAPS `extra` folder. The general ones are [ExternalOptions].
 * A driver has its own in its module, for example the switch for its emulator, and adds them with an [ExternalOptionCatalogue].
 */
interface ExternalOption {

    /** The name of the file. Users and testers know it, so it does not change. */
    val filename: String

    /** An emulated pump, which needs no Bluetooth of the phone. Not an emulated sensor: the pump beside it can be a real one. */
    val isPumpEmulator: Boolean get() = false
}
