package app.aaps.cgm.libre2

import app.aaps.cgm.libre2.nativelib.Libre2Result

/**
 * Finds a sensor that sends data but marks its current value as bad (no signal, temperature out
 * of range and so on).
 *
 * A Bluetooth frame comes every minute and one bad value is normal, so the error is only set after
 * [BAD_IN_ROW] bad frames in a row. An NFC scan is a single reading the user asked for, so a bad
 * scan sets the error at once. Any good value clears it.
 */
class Libre2SignalCheck(
    /** True for a sensor that had the error when the app stopped: then only a good value clears it. */
    startWithError: Boolean = false
) {

    private var badInRow = 0

    var hasError: Boolean = startWithError
        private set

    /** Updates the state from a result the algorithm accepted. Returns [hasError]. */
    fun onResult(result: Libre2Result, warmupMinutes: Int, fromScan: Boolean): Boolean {
        if (result.status != 0 || result.minute < warmupMinutes) return hasError
        if (result.hasGlucose) {
            badInRow = 0
            hasError = false
        } else {
            badInRow = if (fromScan) BAD_IN_ROW else badInRow + 1
            if (badInRow >= BAD_IN_ROW) hasError = true
        }
        return hasError
    }

    fun reset() {
        badInRow = 0
        hasError = false
    }

    companion object {

        const val BAD_IN_ROW = 3
    }
}
