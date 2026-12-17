package app.aaps.plugins.dexcomg7.di

import app.aaps.plugins.dexcomg7.DexcomG7Host
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the G7 driver, read from the app's own graph. Declared in this module rather than
 * in `:app`, so that a build without `:plugins:source:dexcomg7` still compiles (as `EquilAccessors` in `:pump:equil`).
 */
@ContributesTo(AppScope::class)
interface DexcomG7Accessors {

    val dexcomG7Host: DexcomG7Host
}
