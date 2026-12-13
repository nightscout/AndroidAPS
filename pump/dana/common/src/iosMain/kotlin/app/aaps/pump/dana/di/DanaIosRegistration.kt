package app.aaps.pump.dana.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/**
 * iOS runs Dana pumps and has their history database ([DanaHistoryIosBindings]), so what the Dana drivers share
 * ([DanaRegistration]) is here. The Android counterpart is `DanaAndroidRegistration`.
 */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DanaRegistration::class])
object DanaIosRegistration
