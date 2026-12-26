package app.aaps.pump.carelevo.ble.commands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant

internal class SetTimeCommandTest {

    private val fixed = LocalDateTime(2026, 7, 15, 8, 30, 45).toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE) // yy=26, MM=7, dd=15, HH=8, mm=30, ss=45

    @Test
    fun `encode packs opcode subId datetime volume aidMode`() {
        val bytes = SetTimeCommand(subId = 1, volume = 200, aidMode = 0, dateTime = fixed).encode().toList()
        assertEquals(listOf(0x11.toByte(), 1.toByte(),
            26.toByte(), 7.toByte(), 15.toByte(), 8.toByte(), 30.toByte(), 45.toByte(),
            2.toByte(), 0.toByte(), // volume 200 -> [2, 0]
            0.toByte()), bytes.toList())
    }

    @Test
    fun `volume splits into hundreds and remainder`() {
        val bytes = SetTimeCommand(subId = 0, volume = 250, aidMode = 0, dateTime = fixed).encode()
        assertEquals(2.toByte(), bytes[8]) // 250 / 100
        assertEquals(50.toByte(), bytes[9]) // 250 % 100
    }

    @Test
    fun `volume out of range throws`() {
        assertFailsWith<IllegalArgumentException> { SetTimeCommand(0, 400, 0, fixed).encode() }
    }

    @Test
    fun `normal shape decodes 0x71 result`() {
        assertEquals(0, SetTimeCommand(1, 200, 0, fixed).decode(byteArrayOf(0x71, 0x00)).resultCode)
    }

    @Test
    fun `normal shape rejects wrong opcode`() {
        assertFailsWith<IllegalArgumentException> { SetTimeCommand(1, 200, 0, fixed).decode(byteArrayOf(0x72, 0x00)) }
    }

    @Test
    fun `activation shape expects both info report opcodes and shares the request encoding`() {
        val cmd = SetTimeForPatchInfoCommand(subId = 0, volume = 200, aidMode = 0, dateTime = fixed)
        assertEquals(setOf(0x93.toByte(), 0x94.toByte()), cmd.expectedResponseOpcodes)
        assertEquals(SetTimeCommand(0, 200, 0, fixed).encode().toList(), cmd.encode().toList()) // identical 0x11 request
    }

    @Test
    fun `activation shape decodes the two info frames into a PatchInfoResponse`() {
        val rpt1 = byteArrayOf(0x93.toByte(), 0x00) + "EO12507099001".map { it.code.toByte() }.toByteArray()
        val rpt2 = byteArrayOf(0x94.toByte(), 0x00) +
            "T166".map { it.code.toByte() }.toByteArray() +
            byteArrayOf(0, 0, 0, 0, 0) +
            byteArrayOf(1, 2, 3, 4, 5)
        val resp = SetTimeForPatchInfoCommand(0, 200, 0, fixed).decode(
            mapOf(0x93.toByte() to rpt1, 0x94.toByte() to rpt2)
        )
        assertEquals("EO12507099001", resp.serialNumber)
        assertEquals("T166", resp.firmwareVersion)
    }
}
