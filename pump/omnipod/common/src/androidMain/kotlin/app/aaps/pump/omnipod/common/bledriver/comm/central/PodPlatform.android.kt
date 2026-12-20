package app.aaps.pump.omnipod.common.bledriver.comm.central

import android.os.Build
import kotlinx.coroutines.runInterruptible

internal actual fun podBondingSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

actual fun podBondingSettingShown(): Boolean = true

internal actual fun Throwable.isThreadInterruption(): Boolean = this is InterruptedException

internal actual suspend fun <T> runInterruptibly(block: () -> T): T = runInterruptible(block = block)
