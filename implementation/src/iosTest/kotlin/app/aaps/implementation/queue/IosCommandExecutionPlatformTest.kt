package app.aaps.implementation.queue

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What the command queue learns about Bluetooth on iOS. */
class IosCommandExecutionPlatformTest {

    private val central = EmulatedBleCentral()

    /** Only a Bluetooth that the user switched off fails the commands of the queue, not a state iOS has not told yet. */
    @Test fun onlyBluetoothSwitchedOffCountsAsOff() {
        val platform = IosCommandExecutionPlatform { central }
        for (state in AdapterState.entries) {
            central.setAdapterState(state)
            assertEquals(state == AdapterState.OFF, platform.isBluetoothOff(), state.name)
        }
    }

    /** The first use of the central shows the permission dialog of iOS, so making the platform must not do it. */
    @Test fun theCentralIsNotMadeWithThePlatform() {
        var made = false
        val platform = IosCommandExecutionPlatform { central.also { made = true } }
        assertFalse(platform.canSwitchBluetoothOn)
        assertFalse(made)
    }
}
