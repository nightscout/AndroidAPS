package app.aaps.pump.diaconn.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * Android has every port the Diaconn G8 needs (see [DiaconnRegistration]): the history database file, the Diaconn cloud
 * and the Bluetooth of the phone. So the Diaconn G8 is a pump the user can select here.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DiaconnRegistration::class])
object DiaconnAndroidRegistration
