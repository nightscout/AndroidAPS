package app.aaps.pump.carelevo.ble.data

import app.aaps.pump.carelevo.ble.data.DeviceModuleState.Companion.codeToDeviceResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Pure-logic coverage for the Carelevo BLE data layer:
 *  - CarelevoBleEnums.kt   (the adapter state code lookup)
 *  - CarelevoBleModels.kt  (BleState and its one predicate)
 *
 * The rest of the old stack's types went with it; Bluetooth v2 carries the link state now.
 */
internal class CarelevoBleDataTest {

    @Test
    fun `BondingState enumerates all four values`() {
        assertEquals(listOf(BondingState.BOND_NONE, BondingState.BOND_BONDING, BondingState.BOND_BONDED, BondingState.BOND_ERROR), BondingState.entries.toList())
        assertEquals(BondingState.BOND_ERROR, BondingState.valueOf("BOND_ERROR"))
    }

    @Test
    fun `PeripheralConnectionState enumerates all five values`() {
        assertEquals(5, PeripheralConnectionState.entries.size)
    }

    @Test
    fun `ServiceDiscoverState enumerates all four values`() {
        assertEquals(4, ServiceDiscoverState.entries.size)
    }

    @Test
    fun `NotificationState enumerates all three values`() {
        assertEquals(3, NotificationState.entries.size)
    }

    // ---------------------------------------------------------------------------------------------
    // DeviceModuleState.codeToDeviceResult — the Android adapter state broadcast
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `device code lookups map to the right state`() {
        assertEquals(DeviceModuleState.DEVICE_NONE, (-1).codeToDeviceResult())
        assertEquals(DeviceModuleState.DEVICE_STATE_OFF, 10.codeToDeviceResult())
        assertEquals(DeviceModuleState.DEVICE_STATE_TURNING_ON, 11.codeToDeviceResult())
        assertEquals(DeviceModuleState.DEVICE_STATE_ON, 12.codeToDeviceResult())
        assertEquals(DeviceModuleState.DEVICE_STATE_TUNING_OFF, 13.codeToDeviceResult())
    }

    @Test
    fun `invalid device code throws`() {
        assertFailsWith<IllegalArgumentException> { 14.codeToDeviceResult() }
        assertFailsWith<IllegalArgumentException> { 0.codeToDeviceResult() }
    }

    @Test
    fun `DeviceModuleState enumerates all five values`() {
        assertEquals(5, DeviceModuleState.entries.size)
    }

    // ---------------------------------------------------------------------------------------------
    // BleState
    // ---------------------------------------------------------------------------------------------

    private fun state(
        enabled: DeviceModuleState = DeviceModuleState.DEVICE_STATE_ON,
        bonded: BondingState = BondingState.BOND_BONDED,
        discovered: ServiceDiscoverState = ServiceDiscoverState.DISCOVER_STATE_DISCOVERED,
        connected: PeripheralConnectionState = PeripheralConnectionState.CONN_STATE_CONNECTED,
        notification: NotificationState = NotificationState.NOTIFICATION_ENABLED
    ) = BleState(
        isEnabled = enabled,
        isBonded = bonded,
        isServiceDiscovered = discovered,
        isConnected = connected,
        isNotificationEnabled = notification
    )

    @Test
    fun `isAvailable is true unless the module is off`() {
        assertTrue(state(enabled = DeviceModuleState.DEVICE_STATE_ON).isAvailable())
        assertTrue(state(enabled = DeviceModuleState.DEVICE_NONE).isAvailable())
        assertTrue(state(enabled = DeviceModuleState.DEVICE_STATE_TURNING_ON).isAvailable())
        assertFalse(state(enabled = DeviceModuleState.DEVICE_STATE_OFF).isAvailable())
    }

    @Test
    fun `BleState supports value semantics`() {
        assertEquals(state(), state())
        assertNotEquals(state(), state().copy(isBonded = BondingState.BOND_NONE))
    }
}
