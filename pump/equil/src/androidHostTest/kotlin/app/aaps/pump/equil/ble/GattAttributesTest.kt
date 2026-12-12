package app.aaps.pump.equil.ble

import app.aaps.pump.equil.emulator.EquilEmulatorPeripheral
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class GattAttributesTest {

    /** The driver talks to what the emulator offers: a test against the emulator is a test of these ids. */
    @Test
    fun theDriverUsesTheServiceAndCharacteristicOfTheEmulatedPump() {
        assertThat(GattAttributes.SERVICE).isEqualTo(EquilEmulatorPeripheral.SERVICE)
        assertThat(GattAttributes.UART).isEqualTo(EquilEmulatorPeripheral.UART)
    }

    /** The ids of a real Equil, as the version 1 driver used them. */
    @Test
    fun theIdsAreThoseOfARealEquil() {
        assertThat(GattAttributes.SERVICE.value).isEqualTo("0000f000-0000-1000-8000-00805f9b34fb")
        assertThat(GattAttributes.UART.characteristic.value).isEqualTo("0000f001-0000-1000-8000-00805f9b34fb")
    }
}
