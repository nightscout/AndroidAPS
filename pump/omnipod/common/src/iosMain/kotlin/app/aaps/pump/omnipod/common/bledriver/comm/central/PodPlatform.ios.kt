package app.aaps.pump.omnipod.common.bledriver.comm.central

internal actual fun Throwable.isThreadInterruption(): Boolean = false

internal actual suspend fun <T> runInterruptibly(block: () -> T): T = block()
