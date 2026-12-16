package app.aaps.plugins.dexcomg7.driver.parse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The sensor's own session and warm-up length (0x52). The two answers are real ones, seen from a
 * 10-day and a 15-day G7 (AAPS PR 5397).
 *
 * Test names here carry no comma: Kotlin/Native rejects one inside a backtick quoted name.
 */
class G7ExtendedVersionRxTest {

    private fun hex(text: String): ByteArray =
        text.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `a 10-day sensor reads 10 and a half days and 27 minutes`() {
        val info = assertNotNull(G7ExtendedVersionRx.parse(hex("52 00 c0d70d00 5406 00020404 ff 0c00")))
        assertEquals(907_200L, info.sessionLengthSeconds)
        assertEquals(1_620, info.warmupSeconds)
    }

    @Test
    fun `a 15-day sensor reads 15 and a half days and 62 minutes`() {
        val info = assertNotNull(G7ExtendedVersionRx.parse(hex("52 00 406f1400 880e 00010a04 ff 1100")))
        assertEquals(1_339_200L, info.sessionLengthSeconds)
        assertEquals(3_720, info.warmupSeconds)
        assertEquals(1_339_200_000L, info.sessionLengthMs)
    }

    @Test
    fun `another opcode is not an answer`() {
        assertNull(G7ExtendedVersionRx.parse(hex("4e 00 406f1400 880e 00010a04 ff 1100")))
    }

    @Test
    fun `a short packet is not an answer`() {
        assertNull(G7ExtendedVersionRx.parse(hex("52 00 406f1400 880e")))
    }

    @Test
    fun `a session length out of range is a misread`() {
        // 1 day: no sensor runs that short.
        assertNull(G7ExtendedVersionRx.parse(hex("52 00 80510100 880e 00010a04 ff 1100")))
    }

    @Test
    fun `a warm-up of zero is a misread`() {
        assertNull(G7ExtendedVersionRx.parse(hex("52 00 406f1400 0000 00010a04 ff 1100")))
    }

    @Test
    fun `only a warm-up longer than a 10-day sensor has means a 15-day sensor`() {
        val egv2 = G7GlucoseParser.OPCODE_EGV2
        // Field log of 2026-12-16: a 15-day sensor still warmed up at 3481 s.
        assertEquals(G7ExtendedVersionRx.FIFTEEN_DAY, G7ExtendedVersionRx.fromWarmup(egv2, G7CalibrationState.WarmingUp, 3_481))
        assertEquals(G7ExtendedVersionRx.FIFTEEN_DAY, G7ExtendedVersionRx.fromWarmup(egv2, G7CalibrationState.WarmingUp, 2_700))
        assertNull(G7ExtendedVersionRx.fromWarmup(egv2, G7CalibrationState.WarmingUp, 2_699))
        assertNull(G7ExtendedVersionRx.fromWarmup(egv2, G7CalibrationState.WarmingUp, null))
        assertNull(G7ExtendedVersionRx.fromWarmup(egv2, G7CalibrationState.Ok, 3_481))
    }

    @Test
    fun `the warm-up rule does not read the transmitter clock of an older reading as the session age`() {
        assertNull(G7ExtendedVersionRx.fromWarmup(G7GlucoseParser.OPCODE_EGV1, G7CalibrationState.WarmingUp, 3_481))
    }

    @Test
    fun `the request is the opcode alone`() {
        assertEquals(listOf<Byte>(0x52), G7ExtendedVersionRx.request().toList())
    }
}
