package info.nightscout.comboctl.base

/**
 * How the phone opens the RFCOMM connection to the pump.
 */
enum class ConnectionMode {

    /** Without authentication. This works on most phones, and the driver knew only this one before. */
    INSECURE,

    /** Authenticated and encrypted with the key of the Bluetooth pairing. Some phones connect only this way (#5496). */
    AUTHENTICATED
}
