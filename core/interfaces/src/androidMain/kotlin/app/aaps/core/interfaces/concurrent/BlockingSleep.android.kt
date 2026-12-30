package app.aaps.core.interfaces.concurrent

import android.os.SystemClock

actual fun sleepBlocking(ms: Long) = SystemClock.sleep(ms)