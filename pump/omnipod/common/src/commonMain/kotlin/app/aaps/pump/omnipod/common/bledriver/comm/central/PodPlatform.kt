package app.aaps.pump.omnipod.common.bledriver.comm.central

/** An `InterruptedException` on the JVM. Other platforms do not interrupt a thread. */
internal expect fun Throwable.isThreadInterruption(): Boolean

/**
 * Runs the blocking [block] on this thread. When the coroutine is cancelled meanwhile, the JVM interrupts the thread,
 * so a wait in [block] ends early. Other platforms cannot interrupt a thread: there [block] runs to its end.
 */
internal expect suspend fun <T> runInterruptibly(block: () -> T): T
