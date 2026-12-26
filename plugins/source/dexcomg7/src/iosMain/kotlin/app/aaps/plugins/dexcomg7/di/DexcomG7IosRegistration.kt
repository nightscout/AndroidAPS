package app.aaps.plugins.dexcomg7.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo

/** The Dexcom G7 / ONE+ on iOS. The host is `DexcomG7IosHost`. */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [DexcomG7Registration::class])
object DexcomG7IosRegistration
