package app.aaps.pump.diaconn.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has every port the Diaconn G8 needs (see [DiaconnRegistration]), so it is a pump the user can select here:
 *
 * - the history database, [DiaconnHistoryIosBindings],
 * - the Bluetooth check before pairing, `IosBleReadyCheck` in `:implementation`, shared with every driver,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`.
 *
 * The Diaconn cloud needs no port: its client is the same on every platform (`DiaconnHttpCloud`). The Android
 * counterpart is `DiaconnAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DiaconnRegistration::class])
object DiaconnIosRegistration
