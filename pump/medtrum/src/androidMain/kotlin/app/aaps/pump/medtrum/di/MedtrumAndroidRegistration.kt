package app.aaps.pump.medtrum.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/** Android has what the Medtrum needs (see [MedtrumRegistration]): the Bluetooth of the phone and the check before pairing. */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [MedtrumRegistration::class])
object MedtrumAndroidRegistration
