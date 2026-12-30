package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class NeedleAckCommandTest {

    @Test
    fun `encode success is 0x19 0x00`() {
        assertEquals(listOf(0x19.toByte(), 0x00.toByte()), NeedleAckCommand(isSuccess = true).encode().toList().toList())
    }

    @Test
    fun `encode failure is 0x19 0x01`() {
        assertEquals(listOf(0x19.toByte(), 0x01.toByte()), NeedleAckCommand(isSuccess = false).encode().toList().toList())
    }

    @Test
    fun `decode reads result from 0x7A response`() {
        assertEquals(0, NeedleAckCommand(isSuccess = true).decode(byteArrayOf(0x7A, 0x00)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { NeedleAckCommand(isSuccess = true).decode(byteArrayOf(0x79, 0x00)) }
    }
}
