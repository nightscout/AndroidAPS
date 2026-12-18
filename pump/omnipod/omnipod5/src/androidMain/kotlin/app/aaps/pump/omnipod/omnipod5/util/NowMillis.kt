package app.aaps.pump.omnipod.omnipod5.util

import kotlin.time.Clock

/** Milliseconds since 1970 now, the wall clock of the phone on every platform. On Android this is `System.currentTimeMillis()`. */
internal fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
