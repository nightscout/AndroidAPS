package app.aaps.pump.danars.di

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.pump.dana.di.DanaAccessors
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.services.BLEComm
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the Dana RS driver - see [DanaAccessors] for why these are read
 * from the app's graph rather than built by the test, and what contributing them costs.
 *
 * [danaRSBleCentral] is a core type but a Dana binding: [DanaRSTransportBindings] decides between the phone's
 * Bluetooth central and an emulated one that holds the emulated pump, so this is where a test can see which
 * one it got, and reach the emulated pump's test hooks. [danaRSBleComm] gives the pairing state the pair
 * wizard shows.
 */
@ContributesTo(AppScope::class)
interface DanaRSAccessors : DanaAccessors {

    val danaRSPlugin: DanaRSPlugin

    @DanaRSCentral
    val danaRSBleCentral: BleCentral

    val danaRSBleComm: BLEComm
}
