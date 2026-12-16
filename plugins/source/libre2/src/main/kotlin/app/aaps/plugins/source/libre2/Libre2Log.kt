package app.aaps.plugins.source.libre2

import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Markers that can be found with grep, the same way as the Dexcom G7 driver has them.
 * Each line starts with one of them, so a filter like `LIBRE2_BG` finds all glucose lines.
 */
object Libre2LogMarkers {

    /** The logger name. The sensor log screen keeps only the lines of this logger. */
    const val TAG = "LIBRE2"

    /** Link and sensor life: connect, login, streaming, link down, sensor saved or removed. */
    const val SESSION = "LIBRE2_SESSION"

    /** Values of a sensor that is still in warm-up. */
    const val WARMUP = "LIBRE2_WARMUP"

    /** Glucose values: each value from the sensor, and what was stored. */
    const val BG = "LIBRE2_BG"

    /** Everything that failed. */
    const val ERROR = "LIBRE2_ERROR"

    /** Bluetooth scan for the advert of the sensor. */
    const val SCAN = "LIBRE2_SCAN"

    /** Why and when the link is made again. */
    const val RECONNECT = "LIBRE2_RECONNECT"

    /** NFC: reading, starting and pairing the sensor. */
    const val NFC = "LIBRE2_NFC"

    /**
     * Shows only the end of a serial number. A log can be shared, and the full serial is not
     * needed to follow a sensor in it.
     */
    fun maskSerial(serial: String?): String = when {
        serial.isNullOrBlank() -> "-"
        serial.length <= 3     -> "***"
        else                   -> "***" + serial.takeLast(3)
    }

    /** Shows only the end of a Bluetooth address, for the same reason as [maskSerial]. */
    fun maskAddress(address: String?): String = when {
        address.isNullOrBlank() -> "-"
        address.length <= 5     -> "***"
        else                    -> "***" + address.takeLast(5)
    }
}

/**
 * Where the Libre 2 driver writes what it is doing.
 *
 * It goes through slf4j with its own logger, [Libre2LogMarkers.TAG]. AAPS writes everything that
 * comes through slf4j to `AndroidAPS.log`, and Maintenance, Send logs collects that file. The line
 * also goes to logcat under the same tag.
 *
 * This writes every line, also when the `BGSOURCE` log is off in the AAPS log settings. That is on
 * purpose, the same as for the Dexcom G7 driver: these lines are needed when something fails, and a
 * user who has a failure cannot go back in time and turn logging on.
 */
object Libre2Log {

    private val logger: Logger = LoggerFactory.getLogger(Libre2LogMarkers.TAG)

    fun d(message: String) = logger.debug(message)

    fun i(message: String) = logger.info(message)

    fun w(message: String) = logger.warn(message)

    fun e(message: String) = logger.error(message)

    fun e(message: String, cause: Throwable) = logger.error(message, cause)
}
