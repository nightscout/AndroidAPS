package app.aaps.plugins.source.libre2

import org.slf4j.Logger
import org.slf4j.LoggerFactory

private val logger: Logger = LoggerFactory.getLogger(Libre2LogMarkers.TAG)

/** Android and desktop: slf4j, see [Libre2Log]. */
internal actual fun libre2LogWrite(level: Libre2LogLevel, message: String, cause: Throwable?) = when (level) {
    Libre2LogLevel.DEBUG -> logger.debug(message, cause)
    Libre2LogLevel.INFO  -> logger.info(message, cause)
    Libre2LogLevel.WARN  -> logger.warn(message, cause)
    Libre2LogLevel.ERROR -> logger.error(message, cause)
}
