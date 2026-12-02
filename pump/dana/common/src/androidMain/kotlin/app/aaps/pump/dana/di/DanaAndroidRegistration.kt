package app.aaps.pump.dana.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/** Android runs Dana pumps and has their history database, so what the Dana drivers share ([DanaRegistration]) is here. */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DanaRegistration::class])
object DanaAndroidRegistration
