package app.aaps.pump.omnipod.omnipod5.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * Android has every port Omnipod 5 needs (see [O5Registration]): the pod history database file ([O5HistoryBindings]),
 * the Android Keystore for the stored certificates and the Bluetooth of the phone. So Omnipod 5 is a pump the user can
 * select here.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [O5Registration::class])
object O5AndroidRegistration
