package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class AdditionalPrimingCommandTest {

    @Test
    fun `encode is single opcode byte 0x1D`() {
        assertEquals(listOf(0x1D.toByte()), AdditionalPrimingCommand().encode().toList().toList())
    }

    @Test
    fun `decode returns result code`() {
        assertEquals(0, AdditionalPrimingCommand().decode(byteArrayOf(0x7D, 0x00)).resultCode)
    }

    @Test
    fun `decode non-zero result code`() {
        assertEquals(5, AdditionalPrimingCommand().decode(byteArrayOf(0x7D, 0x05)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { AdditionalPrimingCommand().decode(byteArrayOf(0x7C, 0x00)) }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> { AdditionalPrimingCommand().decode(byteArrayOf(0x7D)) }
    }
}
