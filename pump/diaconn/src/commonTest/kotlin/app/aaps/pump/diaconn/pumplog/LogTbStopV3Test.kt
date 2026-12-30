package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LogTbStopV3Test {

    @Test
    fun parseValidLogDataWithComplete() {
        // Given - TB stop completed normally (reason=0)
        // Format: timestamp(4) + typeAndKind(1) + tbInjectRateRatio(2) + reason(1) + tbDttm(4)
        // tbInjectRateRatio: 50120 = 50000 + 120 (120%)
        val hexData = "23C1AB641378C300AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogTbStopV3.LOG_KIND, log.kind)
        assertEquals(50040, log.getTbInjectRateRatio()) // TB rate/ratio
        assertEquals(0, log.reason.toInt()) // Completed
    }

    @Test
    fun parseLogDataWithUserStop() {
        // Given - TB stopped by user (reason=4)
        val hexData = "23C1AB641278C304AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // User stop
    }

    @Test
    fun parseLogDataWithOtherReason() {
        // Given - TB stopped for other reason (reason=6)
        val hexData = "23C1AB641278C306AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertEquals(6, log.reason.toInt()) // Other
    }

    @Test
    fun parseLogDataWithEmergencyStop() {
        // Given - TB stopped by emergency (reason=7)
        val hexData = "23C1AB641278C307AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertEquals(7, log.reason.toInt()) // Emergency stop
    }

    @Test
    fun parseLogDataWithPercentageRate() {
        // Given - TB with percentage rate (150% = 50150)
        val hexData = "23C1AB641296C300AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertTrue(log.getTbInjectRateRatio() > 50000) // Percentage rate
    }

    @Test
    fun parseLogDataWithAbsoluteRate() {
        // Given - TB with absolute rate (2.5 U/h = 1250)
        val hexData = "23C1AB6412E20400AABBCCDD"

        // When
        val log = LogTbStopV3.parse(hexData)

        // Then
        assertTrue(log.getTbInjectRateRatio() < 50000) // Absolute rate
    }

    @Test
    fun getTbInjectRateRatioShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB641378C300AABBCCDD"
        val log = LogTbStopV3.parse(hexData)

        // When
        val ratio = log.getTbInjectRateRatio()

        // Then
        assertTrue(ratio > 0)
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB641378C300AABBCCDD"
        val log = LogTbStopV3.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_TB_STOP_V3")
        assertContains(result, "LOG_KIND=${LogTbStopV3.LOG_KIND.toInt()}")
        assertContains(result, "tbInjectRateRatio=")
        assertContains(result, "reason=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x13.toByte(), LogTbStopV3.LOG_KIND)
    }
}
