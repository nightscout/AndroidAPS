package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class NeedleStatusCommandTest {

    @Test
    fun `encode is 0x1A 0x00`() {
        assertEquals(listOf(0x1A.toByte(), 0x00.toByte()), NeedleStatusCommand().encode().toList().toList())
    }

    @Test
    fun `decode reads result from asymmetric 0x79 response`() {
        assertEquals(0, NeedleStatusCommand().decode(byteArrayOf(0x79, 0x00)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { NeedleStatusCommand().decode(byteArrayOf(0x7A, 0x00)) }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> { NeedleStatusCommand().decode(byteArrayOf(0x79)) }
    }
}
