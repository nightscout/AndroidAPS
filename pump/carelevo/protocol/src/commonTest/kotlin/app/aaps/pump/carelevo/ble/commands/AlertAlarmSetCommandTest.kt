package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class AlertAlarmSetCommandTest {

    @Test
    fun `encode mode=0 is 0x48 0x00`() {
        assertEquals(listOf(0x48.toByte(), 0x00.toByte()), AlertAlarmSetCommand(mode = 0).encode().toList().toList())
    }

    @Test
    fun `encode mode=1 is 0x48 0x01 - raw byte`() {
        assertEquals(listOf(0x48.toByte(), 0x01.toByte()), AlertAlarmSetCommand(mode = 1).encode().toList().toList())
    }

    @Test
    fun `encode high mode wraps to one byte - no range check`() {
        // No bounds check: the mode is emitted as a raw mode.toByte(), so values > 0x7F wrap.
        assertEquals(listOf(0x48.toByte(), 200.toByte()), AlertAlarmSetCommand(mode = 200).encode().toList().toList())
    }

    @Test
    fun `decode returns result code`() {
        assertEquals(0, AlertAlarmSetCommand(mode = 0).decode(byteArrayOf(0xA8.toByte(), 0x00)).resultCode)
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            AlertAlarmSetCommand(mode = 0).decode(byteArrayOf(0x78, 0x00))
        }
    }

    @Test
    fun `decode too short throws`() {
        assertFailsWith<IllegalArgumentException> {
            AlertAlarmSetCommand(mode = 0).decode(byteArrayOf(0xA8.toByte()))
        }
    }
}
