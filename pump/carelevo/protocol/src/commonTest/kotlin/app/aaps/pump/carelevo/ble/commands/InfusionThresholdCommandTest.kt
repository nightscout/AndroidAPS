package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class InfusionThresholdCommandTest {

    @Test
    fun `encode max-speed flag 0x00 with unit-centi value`() {
        assertEquals(listOf(0x17.toByte(), 0x00.toByte(), 2.toByte(), 50.toByte()), InfusionThresholdCommand(isMaxVolume = false, value = 2.5).encode().toList().toList())
    }

    @Test
    fun `encode max-volume flag 0x01`() {
        assertEquals(listOf(0x17.toByte(), 0x01.toByte(), 15.toByte(), 0.toByte()), InfusionThresholdCommand(isMaxVolume = true, value = 15.0).encode().toList().toList())
    }

    @Test
    fun `encode rounds fractional to centi`() {
        assertEquals(listOf(0x17.toByte(), 0x00.toByte(), 0.toByte(), 5.toByte()), InfusionThresholdCommand(isMaxVolume = false, value = 0.05).encode().toList().toList())
    }

    @Test
    fun `decode returns type and result`() {
        val r = InfusionThresholdCommand(isMaxVolume = true, value = 15.0).decode(byteArrayOf(0x77, 0x01, 0x00))
        assertEquals(1, r.type)
        assertEquals(0, r.resultCode)
    }

    @Test
    fun `max-speed above range throws`() {
        assertFailsWith<IllegalArgumentException> { InfusionThresholdCommand(isMaxVolume = false, value = 20.0) }
    }

    @Test
    fun `max-volume above range throws`() {
        assertFailsWith<IllegalArgumentException> { InfusionThresholdCommand(isMaxVolume = true, value = 30.0) }
    }

    @Test
    fun `below minimum throws`() {
        assertFailsWith<IllegalArgumentException> { InfusionThresholdCommand(isMaxVolume = false, value = 0.0) }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            InfusionThresholdCommand(isMaxVolume = true, value = 15.0).decode(byteArrayOf(0x77, 0x01))
        }
    }
}
