package app.aaps.pump.omnipod.common.bledriver.comm.central

import android.os.Build

internal actual fun podBondingSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

internal actual fun Throwable.isThreadInterruption(): Boolean = this is InterruptedException
