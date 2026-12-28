package app.aaps.plugins.source.libre2.decoding

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.posix.getenv

/** A test on the simulator can read the disk of the Mac. The build file says where the files are. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun goldenText(file: String): String {
    val folder = checkNotNull(getenv("LIBRE2_GOLDEN_FILES")?.toKString()) { "LIBRE2_GOLDEN_FILES is not set, see build.gradle.kts" }
    return checkNotNull(NSString.stringWithContentsOfFile("$folder/$file", encoding = NSUTF8StringEncoding, error = null)) { "$folder/$file is missing" }
}
