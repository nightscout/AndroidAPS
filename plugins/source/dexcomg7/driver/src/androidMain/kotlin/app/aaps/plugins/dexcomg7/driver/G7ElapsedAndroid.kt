package app.aaps.plugins.dexcomg7.driver

import android.os.SystemClock

internal actual fun g7ElapsedMs(): Long = SystemClock.elapsedRealtime()
