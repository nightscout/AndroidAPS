package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class NoticeThresholdCommandTest {

    @Test
    fun `encode low-insulin type is 0x15 type value`() {
        assertEquals(listOf(0x15.toByte(), 0x00.toByte(), 30.toByte()), NoticeThresholdCommand(NoticeThresholdCommand.TYPE_LOW_INSULIN, 30).encode().toList().toList())
    }

    @Test
    fun `encode expiry type is 0x15 type value`() {
        assertEquals(listOf(0x15.toByte(), 0x01.toByte(), 100.toByte()), NoticeThresholdCommand(NoticeThresholdCommand.TYPE_EXPIRY, 100).encode().toList().toList())
    }

    @Test
    fun `decode returns echoed type and fabricated result 0`() {
        val r = NoticeThresholdCommand(NoticeThresholdCommand.TYPE_EXPIRY, 100).decode(byteArrayOf(0x75, 0x01))
        assertEquals(1, r.thresholdType)
        assertEquals(0, r.resultCode)
    }

    @Test
    fun `low-insulin value out of range throws`() {
        assertFailsWith<IllegalArgumentException> { NoticeThresholdCommand(NoticeThresholdCommand.TYPE_LOW_INSULIN, 60) }
    }

    @Test
    fun `expiry value out of range throws`() {
        assertFailsWith<IllegalArgumentException> { NoticeThresholdCommand(NoticeThresholdCommand.TYPE_EXPIRY, 200) }
    }

    @Test
    fun `bad type throws`() {
        assertFailsWith<IllegalArgumentException> { NoticeThresholdCommand(2, 30) }
    }

    @Test
    fun `decode wrong opcode throws`() {
        assertFailsWith<IllegalArgumentException> {
            NoticeThresholdCommand(NoticeThresholdCommand.TYPE_EXPIRY, 100).decode(byteArrayOf(0x76, 0x01))
        }
    }
}
