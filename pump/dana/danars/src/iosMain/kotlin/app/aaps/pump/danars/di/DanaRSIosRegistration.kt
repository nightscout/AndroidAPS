package app.aaps.pump.danars.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has every port Dana RS needs (see [DanaRSRegistration]), so Dana RS and Dana-i are pumps the user can select
 * here:
 *
 * - the history database, `DanaHistoryIosBindings` in `:pump:dana:common`,
 * - the Bluetooth check before pairing, `IosBleReadyCheck` in `:implementation`, shared with every driver,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`.
 *
 * The Android counterpart is `DanaRSAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DanaRSRegistration::class])
object DanaRSIosRegistration
