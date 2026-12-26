package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.logging.AAPSLogger
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.autoreleasepool
import platform.Foundation.NSLog
import platform.Foundation.NSString
import platform.Foundation.create
import kotlin.concurrent.Volatile

/** Where the driver's lines go on iOS. */
object G7LogIos {

    /** The app's logger, which writes the log file. Until it is set, the lines go only to the console. */
    @Volatile var logger: AAPSLogger? = null
}

/**
 * The lines go without a tag, because the log settings can switch a tag off, and these lines are always written (see
 * [G7Log]). A pool for each line: the session keeps its thread for days, and nothing else frees what a line leaves.
 */
@OptIn(BetaInteropApi::class)
internal actual fun g7LogWrite(level: G7LogLevel, message: String, cause: Throwable?) = autoreleasepool {
    val logger = G7LogIos.logger
    when {
        logger == null            -> NSLog("%@", NSString.create(string = "$level $message ${cause?.stackTraceToString().orEmpty()}"))
        level != G7LogLevel.ERROR -> logger.debug(message)
        cause == null             -> logger.error(message)
        else                      -> logger.error(message, cause)
    }
}
