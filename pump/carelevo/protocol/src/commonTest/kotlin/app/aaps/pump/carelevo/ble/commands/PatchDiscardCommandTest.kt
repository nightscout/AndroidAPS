package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class PatchDiscardCommandTest {

    @Test
    fun `encode is just 0x36`() {
        assertEquals(listOf(0x36.toByte()), PatchDiscardCommand().encode().toList().toList())
    }

    @Test
    fun `decode returns result code`() {
        assertEquals(0, PatchDiscardCommand().decode(byteArrayOf(0x96.toByte(), 0x00)).resultCode)
    }

    @Test
    fun `decode non-zero result code`() {
        assertEquals(5, PatchDiscardCommand().decode(byteArrayOf(0x96.toByte(), 0x05)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { PatchDiscardCommand().decode(byteArrayOf(0x95.toByte(), 0x00)) }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> { PatchDiscardCommand().decode(byteArrayOf(0x96.toByte())) }
    }
}
