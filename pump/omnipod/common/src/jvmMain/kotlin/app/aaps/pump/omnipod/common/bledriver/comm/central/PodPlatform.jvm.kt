package app.aaps.pump.omnipod.common.bledriver.comm.central

internal actual fun podBondingSupported(): Boolean = false

internal actual fun Throwable.isThreadInterruption(): Boolean = this is InterruptedException
