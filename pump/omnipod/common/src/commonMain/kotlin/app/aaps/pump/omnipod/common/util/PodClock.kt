package app.aaps.pump.omnipod.common.util

/**
 * Milliseconds since the phone started, with the time it slept. The user or the network cannot set this clock, so it
 * gives the order of events that come close together. The stored pod state holds such values, so on Android it must
 * stay `SystemClock.elapsedRealtime()`.
 */
expect fun elapsedRealtimeMillis(): Long
