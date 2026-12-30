package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class BolusCancelCommandTest {

    @Test
    fun `encode is just the opcode 0x2C`() {
        assertEquals(listOf(0x2C.toByte()), BolusCancelCommand().encode().toList().toList())
    }

    @Test
    fun `decode returns result and infused amount`() {
        val r = BolusCancelCommand().decode(byteArrayOf(0x8C.toByte(), 0x00, 3.toByte(), 25.toByte()))
        assertEquals(0, r.resultCode)
        assertEquals(3.25, r.infusedAmount)
    }

    @Test
    fun `decode reads unsigned bytes`() {
        val r = BolusCancelCommand().decode(byteArrayOf(0x8C.toByte(), 0xFF.toByte(), 200.toByte(), 99.toByte()))
        assertEquals(255, r.resultCode)
        assertEquals(200.99, r.infusedAmount)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            BolusCancelCommand().decode(byteArrayOf(0x8B.toByte(), 0x00, 0x00, 0x00))
        }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            BolusCancelCommand().decode(byteArrayOf(0x8C.toByte(), 0x00, 0x00))
        }
    }
}
