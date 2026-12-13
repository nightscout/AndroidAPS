package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class SafetyCheckCommandTest {

    @Test
    fun `encode is a bare 0x12 request`() {
        assertEquals(listOf(0x12.toByte()).groupingBy { it }.eachCount(), SafetyCheckCommand().encode().toList().toList().groupingBy { it }.eachCount())
    }

    @Test
    fun `decode progress frame uses fallback duration and is not terminal`() {
        val cmd = SafetyCheckCommand()
        val r = cmd.decode(byteArrayOf(0x72, SafetyCheckCommand.REP_REQUEST.toByte(), 2, 50)) // size 4 → fallback 210
        assertEquals(SafetyCheckCommand.REP_REQUEST, r.resultCode)
        assertEquals(250, r.insulinVolume) // 2*100 + 50
        assertEquals(210, r.durationSeconds)
        assertFalse(cmd.isTerminal(r))
    }

    @Test
    fun `decode full success frame reads duration and is terminal`() {
        val cmd = SafetyCheckCommand()
        val r = cmd.decode(byteArrayOf(0x72, 0x00, 2, 50, 3, 30)) // SUCCESS, duration 3*60+30
        assertEquals(SafetyCheckCommand.RESULT_SUCCESS, r.resultCode)
        assertEquals(250, r.insulinVolume)
        assertEquals(210, r.durationSeconds)
        assertTrue(cmd.isTerminal(r))
    }

    @Test
    fun `error result codes are terminal`() {
        val cmd = SafetyCheckCommand()
        val expired = cmd.decode(byteArrayOf(0x72, 2, 0, 0)) // EXPIRED
        assertTrue(cmd.isTerminal(expired))
    }

    @Test
    fun `both progress codes are non-terminal`() {
        val cmd = SafetyCheckCommand()
        val p1 = cmd.decode(byteArrayOf(0x72, SafetyCheckCommand.REP_REQUEST.toByte(), 0, 0))
        val p2 = cmd.decode(byteArrayOf(0x72, SafetyCheckCommand.REP_REQUEST1.toByte(), 0, 0))
        assertFalse(cmd.isTerminal(p1))
        assertFalse(cmd.isTerminal(p2))
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> { SafetyCheckCommand().decode(byteArrayOf(0x72, 0x00, 0x00)) }
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> { SafetyCheckCommand().decode(byteArrayOf(0x73, 0x00, 0x00, 0x00)) }
    }
}
