package app.aaps.pump.carelevo.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** The ids of the patch: a wrong one finds no patch at all. They were `BleEnvConfig` in the driver before. */
internal class CarelevoGattTest {

    @Test
    fun `the ids are the ones of the patch`() {
        assertEquals("e1b40001-ffc4-4daa-a49b-1c92f99072ab", CarelevoGatt.SERVICE.value)
        assertEquals("e1b40002-ffc4-4daa-a49b-1c92f99072ab", CarelevoGatt.WRITE.characteristic.value)
        assertEquals("e1b40003-ffc4-4daa-a49b-1c92f99072ab", CarelevoGatt.NOTIFY.characteristic.value)
    }

    @Test
    fun `both characteristics are in the service and differ`() {
        assertEquals(CarelevoGatt.SERVICE, CarelevoGatt.WRITE.service)
        assertEquals(CarelevoGatt.SERVICE, CarelevoGatt.NOTIFY.service)
        assertNotEquals(CarelevoGatt.NOTIFY, CarelevoGatt.WRITE)
    }
}
