package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjection1DayTest {

    @Test
    fun parseValidLogData() {
        // Given - Daily meal and extended bolus totals
        // Format: timestamp(4) + typeAndKind(1) + mealAmount(2) + extAmount(2) + batteryRemain(1)
        // mealAmount: 3000 = 30.0U, extAmount: 500 = 5.0U
        val hexData = "23C1AB642FB80BF40155"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjection1Day.LOG_KIND, log.kind)
        assertEquals(3000, log.mealAmount.toInt()) // 30.0U meal bolus
        assertEquals(500, log.extAmount.toInt()) // 5.0U extended bolus
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithNoExtendedBolus() {
        // Given - Only meal bolus, no extended
        val hexData = "23C1AB642FB80B000055"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertEquals(3000, log.mealAmount.toInt()) // 30.0U meal
        assertEquals(0, log.extAmount.toInt()) // No extended
    }

    @Test
    fun parseLogDataWithNoMealBolus() {
        // Given - Only extended bolus, no meal
        val hexData = "23C1AB642F0000F40155"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertEquals(0, log.mealAmount.toInt()) // No meal
        assertEquals(500, log.extAmount.toInt()) // 5.0U extended
    }

    @Test
    fun parseLogDataWithHighMealAmount() {
        // Given - High meal bolus (100.0U per day)
        val hexData = "23C1AB642F1027F40155"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertEquals(10000, log.mealAmount.toInt()) // 100.0U meal
    }

    @Test
    fun parseLogDataWithHighExtendedAmount() {
        // Given - High extended bolus (20.0U per day)
        val hexData = "23C1AB642FB80BD00755"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertEquals(2000, log.extAmount.toInt()) // 20.0U extended
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery
        val hexData = "23C1AB642FB80BF4011E"

        // When
        val log = LogInjection1Day.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB642FB80BF40155"
        val log = LogInjection1Day.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECTION_1DAY")
        assertContains(result, "LOG_KIND=${LogInjection1Day.LOG_KIND.toInt()}")
        assertContains(result, "mealAmount=")
        assertContains(result, "extAmount=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x2F.toByte(), LogInjection1Day.LOG_KIND)
    }
}
