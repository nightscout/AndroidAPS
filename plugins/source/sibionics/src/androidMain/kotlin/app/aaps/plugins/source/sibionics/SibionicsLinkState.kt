package app.aaps.plugins.source.sibionics

/**
 * Where the driver is with the sensor, in the few steps a user can follow on the plugin screen:
 * connected or not, signed in or not, started or not, data coming or not.
 */
internal enum class SibionicsLinkState {

    /** No driver runs: no sensor is paired, or the pairing wizard is open. */
    STOPPED,

    /** The driver looks for the sensor or waits for the connection. */
    CONNECTING,

    /** The Bluetooth link is up and the driver signs in. */
    SIGNING_IN,

    /**
     * The sensor took the sign-in and the driver sends the activation with the time of the phone.
     * This step is part of every connection. It does not start a running sensor again.
     */
    SIGNED_IN,

    /** The driver asks the sensor for its data. */
    REQUESTING_DATA,

    /** The sensor sends data. */
    STREAMING,

    /** The reset command went to the transmitter, which now starts again. */
    RESETTING,

    /** The sensor did not take the sign-in. The usual cause is a wrong sensor type. */
    SIGN_IN_FAILED,

    /** The link dropped or a step got no answer. The driver connects again by itself. */
    LOST;

    companion object {

        /**
         * The state a status line of the driver stands for, or null for the many lines that are
         * detail for the log only and do not change what the user sees.
         */
        fun fromStatus(status: String): SibionicsLinkState? = when (status) {
            "Connected", "Authenticating", "Probing" -> SIGNING_IN
            "Activating"                             -> SIGNED_IN
            "Requesting data"                        -> REQUESTING_DATA
            "Streaming"                              -> STREAMING
            "reset-sent"                             -> RESETTING
            "Auth failed"                            -> SIGN_IN_FAILED

            "Handshake timeout", "Streaming timeout",
            "connect-callback-timeout", "gatt-setup-timeout" -> LOST

            else                                     -> null
        }
    }
}
