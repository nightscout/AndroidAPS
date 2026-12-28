package app.aaps.plugins.dexcomg7.driver.oem

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.uname
import platform.posix.utsname

internal actual fun g7DeviceManufacturer(): String = "Apple"

/** Apple's name of the model, such as `iPhone17,1`. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun g7DeviceModel(): String = memScoped {
    val system = alloc<utsname>()
    if (uname(system.ptr) == 0) system.machine.toKString() else ""
}
