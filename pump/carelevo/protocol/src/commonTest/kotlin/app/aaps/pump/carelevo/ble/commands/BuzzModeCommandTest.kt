package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class BuzzModeCommandTest {

    @Test
    fun `encode use=true is 0x18 0x01 - double inversion`() {
        assertEquals(listOf(0x18.toByte(), 0x01.toByte()), BuzzModeCommand(use = true).encode().toList().toList())
    }

    @Test
    fun `encode use=false is 0x18 0x00`() {
        assertEquals(listOf(0x18.toByte(), 0x00.toByte()), BuzzModeCommand(use = false).encode().toList().toList())
    }

    @Test
    fun `decode returns result code`() {
        assertEquals(0, BuzzModeCommand(use = true).decode(byteArrayOf(0x78, 0x00)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { BuzzModeCommand(use = true).decode(byteArrayOf(0x79, 0x00)) }
    }
}
