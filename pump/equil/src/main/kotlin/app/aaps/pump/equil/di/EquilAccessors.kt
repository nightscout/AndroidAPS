package app.aaps.pump.equil.di

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.pump.equil.manager.EquilManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the Equil driver.
 *
 * Read from the app's own graph rather than built by the test, because a test that builds its own
 * `EquilManager` is watching an object the pump never writes to. Declared in this module rather than in
 * `:app`, so that removing `:pump:equil` from `settings.gradle` takes the accessors with it instead of
 * failing the app's main compilation - `DanaAccessors` in `:pump:dana:common` carries the longer
 * version of both arguments, and of what contributing them costs.
 */
@ContributesTo(AppScope::class)
interface EquilAccessors {

    val equilManager: EquilManager

    /** The driver's central: an `EmulatedBleCentral` with the emulated pump when the Equil emulator is on. */
    @EquilCentral val equilCentral: BleCentral
}
