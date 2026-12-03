package app.aaps.core.interfaces.concurrent

import platform.Foundation.NSThread

actual fun sleepBlocking(ms: Long) = NSThread.sleepForTimeInterval(ms / 1000.0)