package app.aaps.pump.medtrum.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has what the Medtrum needs (see [MedtrumRegistration]), so it is a pump the user can select here:
 *
 * - the Bluetooth check before pairing, `IosBleReadyCheck` in `:implementation`, shared with every driver,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`,
 * - the injector that fills the packets, `IosMemberInjection` in `:ios:shell`.
 *
 * The Medtrum has not run with a real patch on an iPhone yet. The Android counterpart is `MedtrumAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [MedtrumRegistration::class])
object MedtrumIosRegistration
