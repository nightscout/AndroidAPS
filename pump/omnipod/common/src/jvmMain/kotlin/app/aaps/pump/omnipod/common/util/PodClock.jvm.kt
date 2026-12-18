package app.aaps.pump.omnipod.common.util

/**
 * The JVM cannot read the time since the computer started, so this counts from a point of its own. A value stored by
 * an earlier run of the app is not comparable. The desktop runs no pod.
 */
actual fun elapsedRealtimeMillis(): Long = System.nanoTime() / 1_000_000
