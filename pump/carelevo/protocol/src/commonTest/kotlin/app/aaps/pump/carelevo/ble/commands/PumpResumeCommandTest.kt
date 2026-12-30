package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class PumpResumeCommandTest {

    @Test
    fun `encode mode and subId 4`() {
        assertEquals(listOf(0x27.toByte(), 1.toByte(), 0x04.toByte()), PumpResumeCommand(mode = 1, subId = 4).encode().toList().toList())
    }

    @Test
    fun `encode subId 1`() {
        assertEquals(listOf(0x27.toByte(), 4.toByte(), 0x01.toByte()), PumpResumeCommand(mode = 4, subId = 1).encode().toList().toList())
    }

    @Test
    fun `encode subId 0`() {
        assertEquals(listOf(0x27.toByte(), 2.toByte(), 0x00.toByte()), PumpResumeCommand(mode = 2, subId = 0).encode().toList().toList())
    }

    @Test
    fun `decode full response with subId`() {
        val r = PumpResumeCommand(mode = 1, subId = 4).decode(byteArrayOf(0x87.toByte(), 0x00, 0x03, 0x04))
        assertEquals(0, r.resultCode)
        assertEquals(3, r.mode)
        assertEquals(4, r.subId)
    }

    @Test
    fun `decode short response defaults subId to 0`() {
        val r = PumpResumeCommand(mode = 1, subId = 4).decode(byteArrayOf(0x87.toByte(), 0x00, 0x02))
        assertEquals(0, r.resultCode)
        assertEquals(2, r.mode)
        assertEquals(0, r.subId)
    }

    @Test
    fun `mode below range throws`() {
        assertFailsWith<IllegalArgumentException> { PumpResumeCommand(mode = 0, subId = 4) }
    }

    @Test
    fun `mode above range throws`() {
        assertFailsWith<IllegalArgumentException> { PumpResumeCommand(mode = 5, subId = 4) }
    }

    @Test
    fun `invalid subId throws`() {
        assertFailsWith<IllegalArgumentException> { PumpResumeCommand(mode = 1, subId = 2) }
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            PumpResumeCommand(mode = 1, subId = 4).decode(byteArrayOf(0x88.toByte(), 0x00, 0x01))
        }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            PumpResumeCommand(mode = 1, subId = 4).decode(byteArrayOf(0x87.toByte(), 0x00))
        }
    }
}
