package app.aaps.pump.equil.ble

import app.aaps.pump.equil.emulator.EquilEmulatorPeripheral
import kotlin.test.Test
import kotlin.test.assertEquals

class GattAttributesTest {

    /** The driver talks to what the emulator offers: a test against the emulator is a test of these ids. */
    @Test
    fun theDriverUsesTheServiceAndCharacteristicOfTheEmulatedPump() {
        assertEquals(EquilEmulatorPeripheral.SERVICE, GattAttributes.SERVICE)
        assertEquals(EquilEmulatorPeripheral.UART, GattAttributes.UART)
    }

    /** The ids of a real Equil, as the version 1 driver used them. */
    @Test
    fun theIdsAreThoseOfARealEquil() {
        assertEquals("0000f000-0000-1000-8000-00805f9b34fb", GattAttributes.SERVICE.value)
        assertEquals("0000f001-0000-1000-8000-00805f9b34fb", GattAttributes.UART.characteristic.value)
    }
}
