package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class ExtendBolusCancelCommandTest {

    @Test
    fun `encode is just opcode 0x29`() {
        assertEquals(listOf(0x29.toByte()), ExtendBolusCancelCommand().encode().toList().toList())
    }

    @Test
    fun `decode returns result and infused amount`() {
        val r = ExtendBolusCancelCommand().decode(byteArrayOf(0x89.toByte(), 0x00, 2.toByte(), 50.toByte()))
        assertEquals(0, r.resultCode)
        assertEquals(2.5, r.infusedAmount)
    }

    @Test
    fun `decode reads centi hundredths byte`() {
        val r = ExtendBolusCancelCommand().decode(byteArrayOf(0x89.toByte(), 0x01, 0.toByte(), 5.toByte()))
        assertEquals(1, r.resultCode)
        assertEquals(0.05, r.infusedAmount)
    }

    @Test
    fun `decode reads high unsigned bytes`() {
        val r = ExtendBolusCancelCommand().decode(byteArrayOf(0x89.toByte(), 0x00, 200.toByte(), 99.toByte()))
        assertEquals(200.99, r.infusedAmount)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            ExtendBolusCancelCommand().decode(byteArrayOf(0x88.toByte(), 0x00, 0x00, 0x00))
        }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            ExtendBolusCancelCommand().decode(byteArrayOf(0x89.toByte(), 0x00, 0x00))
        }
    }
}
