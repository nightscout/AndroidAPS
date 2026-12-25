package app.aaps.pump.omnipod.dash.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * Android has every port Omnipod Dash needs (see [DashRegistration]): the pod history database file
 * ([OmnipodDashHistoryBindings]) and the Bluetooth of the phone. So Omnipod Dash is a pump the user can select here.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DashRegistration::class])
object DashAndroidRegistration
