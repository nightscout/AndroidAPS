package app.aaps.pump.omnipod.common.bledriver.comm.central

import kotlinx.coroutines.runInterruptible

internal actual fun podBondingSupported(): Boolean = false

actual fun podBondingSettingShown(): Boolean = false

internal actual fun Throwable.isThreadInterruption(): Boolean = this is InterruptedException

internal actual suspend fun <T> runInterruptibly(block: () -> T): T = runInterruptible(block = block)
