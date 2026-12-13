package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class TempBasalCancelCommandTest {

    @Test
    fun `encode is single opcode byte 0x2D`() {
        assertEquals(listOf(0x2D.toByte()), TempBasalCancelCommand().encode().toList().toList())
    }

    @Test
    fun `decode returns result code`() {
        assertEquals(0, TempBasalCancelCommand().decode(byteArrayOf(0x8D.toByte(), 0x00)).resultCode)
    }

    @Test
    fun `decode returns non-zero result code`() {
        assertEquals(5, TempBasalCancelCommand().decode(byteArrayOf(0x8D.toByte(), 0x05)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { TempBasalCancelCommand().decode(byteArrayOf(0x8C.toByte(), 0x00)) }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> { TempBasalCancelCommand().decode(byteArrayOf(0x8D.toByte())) }
    }
}
