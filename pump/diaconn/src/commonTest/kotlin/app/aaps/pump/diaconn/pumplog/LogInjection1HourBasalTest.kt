package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjection1HourBasalTest {

    @Test
    fun parseValidLogData() {
        // Given - 1 hour basal injection record
        // Format: timestamp(4) + typeAndKind(1) + tbBeforeAmount(2) + tbAfterAmount(2) + batteryRemain(1) + remainTotalAmount(2)
        // tbBeforeAmount: 100 = 1.0U, tbAfterAmount: 120 = 1.2U (with TB adjustment)
        val hexData = "23C1AB642C6400780055983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjection1HourBasal.LOG_KIND, log.kind)
        assertEquals(100, log.beforeAmount.toInt()) // 1.0U before TB
        assertEquals(120, log.afterAmount.toInt()) // 1.2U after TB
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithNoTempBasal() {
        // Given - Basal with no TB adjustment (same before/after)
        val hexData = "23C1AB642C6400640055983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertEquals(100, log.beforeAmount.toInt()) // 1.0U
        assertEquals(100, log.afterAmount.toInt()) // 1.0U (no change)
    }

    @Test
    fun parseLogDataWithHighBasalRate() {
        // Given - High basal rate (5.0U per hour)
        val hexData = "23C1AB642CF401F40155983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertEquals(500, log.beforeAmount.toInt()) // 5.0U
        assertEquals(500, log.afterAmount.toInt()) // 5.0U
    }

    @Test
    fun parseLogDataWithLowBasalRate() {
        // Given - Low basal rate (0.1U per hour)
        val hexData = "23C1AB642C0A000A0055983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertEquals(10, log.beforeAmount.toInt()) // 0.1U
        assertEquals(10, log.afterAmount.toInt()) // 0.1U
    }

    @Test
    fun parseLogDataWithTempBasalIncrease() {
        // Given - TB increased basal (1.0U -> 2.0U, 200% TB)
        val hexData = "23C1AB642C6400C80055983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertEquals(100, log.beforeAmount.toInt()) // 1.0U before
        assertEquals(200, log.afterAmount.toInt()) // 2.0U after (doubled)
    }

    @Test
    fun parseLogDataWithTempBasalDecrease() {
        // Given - TB decreased basal (1.0U -> 0.5U, 50% TB)
        val hexData = "23C1AB642C6400320055983A"

        // When
        val log = LogInjection1HourBasal.parse(hexData)

        // Then
        assertEquals(100, log.beforeAmount.toInt()) // 1.0U before
        assertEquals(50, log.afterAmount.toInt()) // 0.5U after (halved)
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB642C6400780055983A"
        val log = LogInjection1HourBasal.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECTION_1HOUR_BASAL")
        assertContains(result, "LOG_KIND=${LogInjection1HourBasal.LOG_KIND.toInt()}")
        assertContains(result, "tbBeforeAmount=")
        assertContains(result, "tbAfterAmount=")
        assertContains(result, "batteryRemain=")
        assertContains(result, "remainTotalAmount=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x2C.toByte(), LogInjection1HourBasal.LOG_KIND)
    }
}
