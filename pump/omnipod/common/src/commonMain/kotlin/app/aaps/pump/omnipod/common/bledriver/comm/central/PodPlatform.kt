package app.aaps.pump.omnipod.common.bledriver.comm.central

/**
 * Whether the app can bond with a pod. Android: from Android 15, as the old code had it. iOS pairs by itself when the
 * pod asks for it, and the desktop has no pods.
 */
internal expect fun podBondingSupported(): Boolean

/**
 * Whether the settings show the bonding switch. Android: on every phone, as before the move to shared code; the switch
 * says that it has no effect below Android 15. On iOS the system pairs by itself and the desktop has no pods, so there
 * the switch would do nothing and is not shown.
 */
expect fun podBondingSettingShown(): Boolean

/** An `InterruptedException` on the JVM. Other platforms do not interrupt a thread. */
internal expect fun Throwable.isThreadInterruption(): Boolean

/**
 * Runs the blocking [block] on this thread. When the coroutine is cancelled meanwhile, the JVM interrupts the thread,
 * so a wait in [block] ends early. Other platforms cannot interrupt a thread: there [block] runs to its end.
 */
internal expect suspend fun <T> runInterruptibly(block: () -> T): T
