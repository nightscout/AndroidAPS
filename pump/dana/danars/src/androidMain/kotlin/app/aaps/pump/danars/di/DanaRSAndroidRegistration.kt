package app.aaps.pump.danars.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/** Android has every port Dana RS needs (see [DanaRSRegistration]), so Dana RS is a pump the user can select here. */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DanaRSRegistration::class])
object DanaRSAndroidRegistration