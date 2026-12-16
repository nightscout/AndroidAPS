package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjection1DayBasalTest {

    @Test
    fun parseValidLogData() {
        // Given - Daily basal total
        // Format: timestamp(4) + typeAndKind(1) + amount(2) + batteryRemain(1)
        // amount: 2400 = 24.0U per day
        val hexData = "23C1AB642E600955"

        // When
        val log = LogInjection1DayBasal.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjection1DayBasal.LOG_KIND, log.kind)
        assertEquals(2400, log.amount.toInt()) // 24.0U per day
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithLowDailyBasal() {
        // Given - Low daily basal (5.0U per day)
        val hexData = "23C1AB642EF40155"

        // When
        val log = LogInjection1DayBasal.parse(hexData)

        // Then
        assertEquals(500, log.amount.toInt()) // 5.0U per day
    }

    @Test
    fun parseLogDataWithHighDailyBasal() {
        // Given - High daily basal (60.0U per day)
        val hexData = "23C1AB642E701755"

        // When
        val log = LogInjection1DayBasal.parse(hexData)

        // Then
        assertEquals(6000, log.amount.toInt()) // 60.0U per day
    }

    @Test
    fun parseLogDataWithModerateDailyBasal() {
        // Given - Moderate daily basal (36.0U per day, typical 1.5U/h)
        val hexData = "23C1AB642E100E55"

        // When
        val log = LogInjection1DayBasal.parse(hexData)

        // Then
        assertEquals(3600, log.amount.toInt()) // 36.0U per day
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery
        val hexData = "23C1AB642E60091E"

        // When
        val log = LogInjection1DayBasal.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB642E600955"
        val log = LogInjection1DayBasal.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECTION_1DAY_BASAL")
        assertContains(result, "LOG_KIND=${LogInjection1DayBasal.LOG_KIND.toInt()}")
        assertContains(result, "amount=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x2E.toByte(), LogInjection1DayBasal.LOG_KIND)
    }
}
