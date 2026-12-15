package app.aaps.implementation.pump.ble

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.ui.CoreUiStrings
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the iOS Bluetooth check shows for each adapter state, before and after it called `onReady`. */
class IosBleReadyCheckTest {

    @Test
    fun `Bluetooth on lets the wizard go on`() {
        assertEquals(BleReadyView.Ready, bleReadyView(AdapterState.ON, readyCalled = false))
    }

    @Test
    fun `Bluetooth off says so`() {
        assertEquals(BleReadyView.Message(CoreUiStrings.ble_not_enabled), bleReadyView(AdapterState.OFF, readyCalled = false))
    }

    @Test
    fun `Bluetooth not allowed says the permission is missing`() {
        assertEquals(
            BleReadyView.Message(CoreUiStrings.ble_permissions_missing),
            bleReadyView(AdapterState.UNAUTHORIZED, readyCalled = false)
        )
    }

    @Test
    fun `no Bluetooth says it is not supported`() {
        assertEquals(
            BleReadyView.Message(CoreUiStrings.ble_not_supported),
            bleReadyView(AdapterState.UNSUPPORTED, readyCalled = false)
        )
    }

    /** CoreBluetooth reports the real state a moment later. A dialog now would flash a false "Bluetooth is off". */
    @Test
    fun `an unknown state waits and never lets the wizard go on`() {
        assertEquals(BleReadyView.Waiting, bleReadyView(AdapterState.UNKNOWN, readyCalled = false))
    }

    /** Off and on again after `onReady`: the wizard has started its scan, and must not get a second `onReady` or a dialog. */
    @Test
    fun `after onReady nothing is shown or called whatever the state`() {
        AdapterState.entries.forEach { state ->
            assertEquals(BleReadyView.Done, bleReadyView(state, readyCalled = true), "state $state")
        }
    }
}
