package app.aaps.pump.equil.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * Android has every port the Equil needs (see [EquilRegistration]): the history database file ([EquilHistoryBindings])
 * and the Bluetooth of the phone. So the Equil is a pump the user can select here.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [EquilRegistration::class, EquilHistoryBindings::class])
object EquilAndroidRegistration
