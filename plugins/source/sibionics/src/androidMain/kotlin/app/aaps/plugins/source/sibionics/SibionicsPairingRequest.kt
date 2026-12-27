package app.aaps.plugins.source.sibionics

/**
 * Process-local handoff from the setup activity to the plugin.
 *
 * The activity is started from the plugin in the same process. Injecting the full Metro graph into
 * an activity would add a new entry point to the app graph for one screen, so the activity writes
 * the pairing result here and the plugin consumes it on its next onStart(). Nothing survives a
 * process restart — the durable state stays in Preferences/the registry as before.
 */
object SibionicsPairingRequest {
    @Volatile
    var pending: Pairing? = null

    /** Registered by the plugin while it runs, so a pairing takes effect without a source toggle. */
    @Volatile
    var onSubmitted: (() -> Unit)? = null

    fun submit(pairing: Pairing) {
        pending = pairing
        onSubmitted?.invoke()
    }

    data class Pairing(
        val qrPayload: String,
        val bleAddress: String,
        val variantId: String,
        /** Bluetooth name of a Sibionics 2 transmitter, read from its printed code. Empty for other types. */
        val transmitterName: String = "",
        /** Clear the transmitter memory at the first connection. Asked for a Sibionics 2 only. */
        val resetTransmitter: Boolean = false,
    )
}
