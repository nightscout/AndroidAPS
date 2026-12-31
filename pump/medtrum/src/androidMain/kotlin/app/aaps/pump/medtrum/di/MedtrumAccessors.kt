package app.aaps.pump.medtrum.di

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.pump.medtrum.MedtrumPump
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the Medtrum driver, read from the app's own graph. `DanaAccessors` says why it is
 * declared here and not in `:app`.
 */
@ContributesTo(AppScope::class)
interface MedtrumAccessors {

    val medtrumPump: MedtrumPump

    /** The driver's central: an `EmulatedBleCentral` with the emulated base when the Medtrum emulator is on. */
    @MedtrumCentral val medtrumCentral: BleCentral
}
