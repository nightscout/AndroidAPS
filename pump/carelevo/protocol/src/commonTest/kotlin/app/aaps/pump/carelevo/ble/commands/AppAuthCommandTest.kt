package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class AppAuthCommandTest {

    @Test
    fun `encode is opcode 0x4B then raw key byte`() {
        assertEquals(listOf(0x4B.toByte(), 0x2A.toByte()), AppAuthCommand(key = 0x2A).encode().toList().toList())
    }

    @Test
    fun `encode carries high key value as raw byte`() {
        assertEquals(listOf(0x4B.toByte(), 0xFF.toByte()), AppAuthCommand(key = 255).encode().toList().toList())
    }

    @Test
    fun `decode returns result code from byte 1`() {
        val r = AppAuthCommand(key = 1).decode(byteArrayOf(0xBB.toByte(), 0x00))
        assertEquals(0, r.resultCode)
    }

    @Test
    fun `decode reads non-zero result unsigned`() {
        val r = AppAuthCommand(key = 1).decode(byteArrayOf(0xBB.toByte(), 0x80.toByte()))
        assertEquals(128, r.resultCode)
    }

    @Test
    fun `key below range throws`() {
        assertFailsWith<IllegalArgumentException> { AppAuthCommand(key = -1) }
    }

    @Test
    fun `key above range throws`() {
        assertFailsWith<IllegalArgumentException> { AppAuthCommand(key = 256) }
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            AppAuthCommand(key = 1).decode(byteArrayOf(0x4B, 0x00))
        }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            AppAuthCommand(key = 1).decode(byteArrayOf(0xBB.toByte()))
        }
    }
}
