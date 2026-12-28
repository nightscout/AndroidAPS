package app.aaps.pump.omnipod.omnipod5.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS has every port Omnipod 5 needs (see [O5Registration]), so it is a pump the user can select here:
 *
 * - the pod history database, [O5HistoryIosBindings],
 * - the key store for the controller certificates, [O5SecurityIosBindings],
 * - the import of the certificate from the vendor page, `O5CredentialWebImport.ios.kt`, a WKWebView with the same
 *   bridge the page already calls on Android,
 * - the phone's Bluetooth central, `IosBleCentral` in `:implementation`. The driver asks for it through
 *   [OmnipodO5Central], which gives the emulated pod instead when the emulator option is on,
 * - how long ago a reading was taken, `OmnipodCommonIosBindings` in `:pump:omnipod:common`, which contributes itself.
 *
 * Omnipod 5 has not run with a real pod on an iPhone yet. The Android counterpart is [O5AndroidRegistration].
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [O5Registration::class, O5HistoryIosBindings::class, O5SecurityIosBindings::class])
object O5IosRegistration
