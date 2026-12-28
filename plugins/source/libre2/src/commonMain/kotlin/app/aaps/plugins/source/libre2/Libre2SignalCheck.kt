package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.decoding.Libre2Result

/**
 * Finds a sensor that sends data but marks its current value as bad (no signal, temperature out
 * of range and so on), or whose data cannot be decoded.
 *
 * A Bluetooth frame comes every minute and one bad value is normal, so the error is only set after
 * [BAD_IN_ROW] bad frames in a row. In the same way it is only cleared after [GOOD_IN_ROW] good frames
 * in a row: a sensor that changes between good and bad keeps one error with one start, and does not
 * raise a new alarm each time. An NFC scan is a single reading the user asked for, so a scan sets or
 * clears the error at once.
 *
 * Only a bad scan that has just paired the sensor says nothing: a sensor that another app read until now can give no
 * value in its first scan and good ones a few minutes later. The frames that come next decide.
 */
class Libre2SignalCheck(
    /**
     * True for a sensor that had the error when the app stopped. It is cleared as every error: by [GOOD_IN_ROW] good
     * frames in a row, or by one good scan.
     */
    startWithError: Boolean = false
) {

    private var badInRow = 0
    private var goodInRow = 0

    var hasError: Boolean = startWithError
        private set

    /**
     * Updates the state from a result the algorithm accepted. Returns [hasError].
     *
     * @param justPaired true for a scan that has paired the sensor.
     */
    fun onResult(result: Libre2Result, warmupMinutes: Int, fromScan: Boolean, justPaired: Boolean = false): Boolean {
        if (result.status != 0 || result.minute < warmupMinutes) return hasError
        if (result.hasGlucose) {
            badInRow = 0
            goodInRow = if (fromScan) GOOD_IN_ROW else goodInRow + 1
            if (goodInRow >= GOOD_IN_ROW) hasError = false
        } else if (!justPaired) {
            goodInRow = 0
            badInRow = if (fromScan) BAD_IN_ROW else badInRow + 1
            if (badInRow >= BAD_IN_ROW) hasError = true
        }
        return hasError
    }

    /** A frame that the algorithm could not decode counts as a bad one. Returns [hasError]. */
    fun onUndecoded(): Boolean {
        goodInRow = 0
        badInRow++
        if (badInRow >= BAD_IN_ROW) hasError = true
        return hasError
    }

    companion object {

        const val BAD_IN_ROW = 3
        const val GOOD_IN_ROW = 3
    }
}
