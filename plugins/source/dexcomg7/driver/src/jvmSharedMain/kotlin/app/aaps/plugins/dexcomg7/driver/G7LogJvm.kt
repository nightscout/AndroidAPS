package app.aaps.plugins.dexcomg7.driver

import org.slf4j.Logger
import org.slf4j.LoggerFactory

private val logger: Logger = LoggerFactory.getLogger(G7LogMarkers.TAG)

/**
 * Android and desktop sink: slf4j, which AAPS on Android already copies into `AndroidAPS.log` and into logcat under the
 * same tag as before. See `G7Log` for why this driver does not log straight to Android.
 */
internal actual fun g7LogWrite(level: G7LogLevel, message: String, cause: Throwable?) {
    when (level) {
        G7LogLevel.DEBUG -> logger.debug(message)
        G7LogLevel.INFO  -> logger.info(message)
        G7LogLevel.WARN  -> logger.warn(message)
        G7LogLevel.ERROR -> if (cause == null) logger.error(message) else logger.error(message, cause)
    }
}
