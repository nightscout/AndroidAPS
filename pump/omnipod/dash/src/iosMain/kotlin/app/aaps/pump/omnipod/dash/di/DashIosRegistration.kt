package app.aaps.pump.omnipod.dash.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has every port Omnipod Dash needs (see [DashRegistration]), so it is a pump the user can select here:
 *
 * - the pod history database, [DashHistoryIosBindings],
 * - the Bluetooth check before pairing, `IosBleReadyCheck` in `:implementation`, shared with every driver,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`. The driver asks for it through
 *   [OmnipodDashCentral], which gives the emulated pod instead when the emulator option is on,
 * - how long ago a reading was taken, `OmnipodCommonIosBindings` in `:pump:omnipod:common`, which contributes
 *   itself.
 *
 * Omnipod Dash has not run with a real pod on an iPhone yet. The Android counterpart is `DashAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DashRegistration::class, DashHistoryIosBindings::class])
object DashIosRegistration
