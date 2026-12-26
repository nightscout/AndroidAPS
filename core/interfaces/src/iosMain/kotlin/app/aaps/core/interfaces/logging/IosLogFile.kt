package app.aaps.core.interfaces.logging

import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/** Where the app writes its log on iOS. A full file is moved to `$NAME.1`, and a new one starts. */
object IosLogFile {

    const val NAME = "aaps.log"

    /** The app's Documents folder. */
    fun directory(): String? =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
}
