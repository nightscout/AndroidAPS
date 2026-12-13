package app.aaps.pump.equil.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has every port the Equil needs (see [EquilRegistration]), so it is a pump the user can select here:
 *
 * - the history database, [EquilHistoryIosBindings],
 * - the Bluetooth check before pairing, `IosBleReadyCheck` in `:implementation`, shared with every driver,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`. The pump's state comes from its
 *   advertisement, which `EquilAdvertisement.statusOf` reads in the iOS form too.
 *
 * The Equil has not run with a real pump on an iPhone yet. The Android counterpart is `EquilAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [EquilRegistration::class, EquilHistoryIosBindings::class])
object EquilIosRegistration
