package app.aaps.plugins.source.libre2.ble

/**
 * The wait before a new link after this app closed a link that was up. From JugglucoNG #937 (d3a1c7e063, 30400617b0).
 *
 * After the app closes a link, Android can keep the radio link alive for a moment. A new connect in that time lands on
 * the old link, and the sensor, which saw no disconnect, does not answer the login. In a JugglucoNG trace, 0 of 69 such
 * quick reconnects logged in. Waiting [RELINK_DELAY_MS] lets the old link drop, so the sensor starts a new session.
 *
 * A drop that the sensor or the radio reports needs no wait: then the old link is already gone.
 */
class Libre2RelinkWait(private val clock: () -> Long) {

    private var linkUp = false
    private var notBefore = 0L

    /** Call when a link connects. */
    fun onLinkUp() {
        linkUp = true
    }

    /** Call when the app itself closes or disconnects the link. Starts the wait if the link was up. */
    fun onOwnClose() {
        if (linkUp) notBefore = clock() + RELINK_DELAY_MS
        linkUp = false
    }

    /** Call when the link is gone for another reason. */
    fun onLinkDown() {
        linkUp = false
    }

    /** Milliseconds to wait before the next connect, 0 when it can start now. */
    fun waitMs(): Long = (notBefore - clock()).coerceAtLeast(0L)

    companion object {

        const val RELINK_DELAY_MS = 5_000L
    }
}
