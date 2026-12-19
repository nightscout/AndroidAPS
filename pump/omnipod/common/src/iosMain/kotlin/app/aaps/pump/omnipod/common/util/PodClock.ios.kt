package app.aaps.pump.omnipod.common.util

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime_nsec_np

/** On Apple systems this clock counts the time asleep too, as Android's `elapsedRealtime` does. */
@OptIn(ExperimentalForeignApi::class)
actual fun elapsedRealtimeMillis(): Long = (clock_gettime_nsec_np(CLOCK_MONOTONIC.convert()) / 1_000_000u).toLong()
