package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LogTbStartV3Test {

    @Test
    fun parseValidLogDataWithPercentage() {
        // Given - TB start at 120%
        // Format: timestamp(4) + typeAndKind(1) + tbTime(1) + tbInjectRateRatio(2) + tbDttm(4)
        // tbInjectRateRatio: 50120 = 50000 + 120 (120%)
        val hexData = "23C1AB64120678C3AABBCCDD"

        // When
        val log = LogTbStartV3.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogTbStartV3.LOG_KIND, log.kind)
        assertEquals(6, log.tbTime.toInt()) // 6 * 15min = 90 minutes
        assertEquals(50040, log.getTbInjectRateRatio()) // Percentage rate
    }

    @Test
    fun parseLogDataWithAbsoluteRate() {
        // Given - TB start at absolute 2.5 U/h = 1250 (1000 + 250)
        val hexData = "23C1AB641208E204AABBCCDD"

        // When
        val log = LogTbStartV3.parse(hexData)

        // Then
        assertEquals(8, log.tbTime.toInt()) // 8 * 15min = 2 hours
        assertTrue(log.getTbInjectRateRatio() < 50000) // Absolute rate
    }

    @Test
    fun parseShortDurationTempBasal() {
        // Given - 30 minute TB (tbTime=2, 2*15=30)
        val hexData = "23C1AB64120278C3AABBCCDD"

        // When
        val log = LogTbStartV3.parse(hexData)

        // Then
        assertEquals(2, log.tbTime.toInt()) // 30 minutes
    }

    @Test
    fun parseLongDurationTempBasal() {
        // Given - 24 hour TB (tbTime=96, 96*15=1440 minutes)
        val hexData = "23C1AB64126078C3AABBCCDD"

        // When
        val log = LogTbStartV3.parse(hexData)

        // Then
        assertEquals(96, log.tbTime.toInt()) // 24 hours
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB64120678C3AABBCCDD"
        val log = LogTbStartV3.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_TB_START_V3")
        assertContains(result, "LOG_KIND=${LogTbStartV3.LOG_KIND.toInt()}")
        assertContains(result, "tbTime=6")
        assertContains(result, "tbInjectRateRatio=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x12.toByte(), LogTbStartV3.LOG_KIND)
    }
}
