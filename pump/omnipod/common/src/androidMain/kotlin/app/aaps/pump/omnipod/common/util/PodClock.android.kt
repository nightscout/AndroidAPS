package app.aaps.pump.omnipod.common.util

import android.os.SystemClock

actual fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()
