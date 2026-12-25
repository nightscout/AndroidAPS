package app.aaps.plugins.source.libre2.ble

/**
 * Counts the logins that the sensor refused, one after the other. When there are too many, the sensor has lost the
 * pairing, and only a new NFC pairing helps. Without the count the link would try for ever, and the user is not told.
 */
class Libre2LoginFailures {

    var count: Int = 0
        private set

    private var limit = GEN1_LIMIT

    /** True when the pairing is lost. */
    val pairingLost: Boolean get() = count >= limit

    /** Call for a new link to a sensor of [generation]. */
    fun reset(generation: Int) {
        count = 0
        limit = if (generation == 2) GEN2_LIMIT else GEN1_LIMIT
    }

    fun onRefused() {
        count++
    }

    fun onAccepted() {
        count = 0
    }

    companion object {

        /** The same rule as Juggluco: two refused unlocks. */
        const val GEN1_LIMIT = 2

        /**
         * A gen 2 login has several steps, and the sensor can also end the link in one of them for another reason, for
         * example a weak signal. So it needs more in a row.
         */
        const val GEN2_LIMIT = 5
    }
}
