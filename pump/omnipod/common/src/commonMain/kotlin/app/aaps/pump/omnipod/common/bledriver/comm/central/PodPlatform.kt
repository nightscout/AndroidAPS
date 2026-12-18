package app.aaps.pump.omnipod.common.bledriver.comm.central

/**
 * Whether the app can bond with a pod. Android: from Android 15, as the old code had it. iOS pairs by itself when the
 * pod asks for it, and the desktop has no pods.
 */
internal expect fun podBondingSupported(): Boolean

/** An `InterruptedException` on the JVM. Other platforms do not interrupt a thread. */
internal expect fun Throwable.isThreadInterruption(): Boolean
