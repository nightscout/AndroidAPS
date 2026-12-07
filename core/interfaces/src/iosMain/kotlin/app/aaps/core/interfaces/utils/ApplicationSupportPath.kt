package app.aaps.core.interfaces.utils

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * A file in Application Support, making the directory if it is not there yet: iOS does not create it for the app, and
 * SQLite cannot create a file in a directory that does not exist.
 *
 * It is where a pump driver keeps its own database (Dana, Diaconn G8), as AAPS keeps its own. Unlike Documents, the Files
 * app does not show it, so a user cannot delete the file there, and Room would then quietly start an empty one. It is
 * private to the app and still in the phone backup.
 *
 * `IosAppDatabaseBuilder` has the same few lines, because `:database:impl` depends on no other module.
 */
@OptIn(ExperimentalForeignApi::class)
fun applicationSupportPath(fileName: String): String {
    val manager = NSFileManager.defaultManager
    val base = manager.URLsForDirectory(directory = NSApplicationSupportDirectory, inDomains = NSUserDomainMask).first() as NSURL
    base.path?.let { path ->
        if (!manager.fileExistsAtPath(path)) {
            manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        }
    }
    return requireNotNull(base.URLByAppendingPathComponent(fileName)?.path) { "could not place $fileName inside $base" }
}
