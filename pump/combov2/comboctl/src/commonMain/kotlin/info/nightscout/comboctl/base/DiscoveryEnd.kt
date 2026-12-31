package info.nightscout.comboctl.base

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Decides when the search for a new pump ends, if no pump is found.
 *
 * The pump finds the phone only while the phone is discoverable, and Android tells each change of that. "Not
 * discoverable" does not always mean that the time is over: it can come before the user has allowed the search, and
 * it can be a short break. Both ended the search much too early (#5496).
 *
 * All times count from the start of the search.
 *
 * @param duration How long the phone shall be discoverable.
 */
class DiscoveryEnd(private val duration: Duration) {

    private var timeOver = duration
    private var wasDiscoverable = false
    private var hiddenSince: Duration? = null
    private var pumpSeen = false

    /** When the search ends, if nothing else happens. */
    val endsAt: Duration
        get() {
            val hiddenSince = hiddenSince
            // The pump has the address of the phone once it was seen. The phone need not be discoverable any more.
            return if (hiddenSince == null || pumpSeen) timeOver else minOf(timeOver, hiddenSince + BREAK_LIMIT)
        }

    /** Android told that the phone is discoverable now, or that it is not. */
    fun onScanMode(discoverable: Boolean, now: Duration) {
        if (discoverable) {
            // Android counts the time from the moment the user allows it.
            if (!wasDiscoverable) timeOver = now + duration
            wasDiscoverable = true
            hiddenSince = null
        } else if (wasDiscoverable && hiddenSince == null) {
            hiddenSince = now
        }
    }

    /** The pump has connected for the first time. It connects again when the Bluetooth pairing is done. */
    fun onPumpSeen() {
        pumpSeen = true
    }

    companion object {

        /** A phone that is not discoverable for longer does not become so again by itself. */
        val BREAK_LIMIT = 5.seconds
    }
}
