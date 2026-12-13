package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectMealFailTest {

    @Test
    fun parseValidLogDataWithBlockageReason() {
        // Given - Meal bolus failed at breakfast due to injection blockage
        // Format: timestamp(4) + typeAndKind(1) + setAmount(2) + injectAmount(2) + injectTime(1) + time(1) + reason(1)
        // setAmount: 4750 = 47.5U, injectAmount: 2000 = 20.0U, time: 1=breakfast, reason: 1=blockage
        val hexData = "23C1AB64098E12D0077C0101"

        // When
        val log = LogInjectMealFail.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectMealFail.LOG_KIND, log.kind)
        assertEquals(2000, log.injectAmount.toInt()) // 20.0U actually injected
        assertEquals(1, log.time.toInt()) // Breakfast
        assertEquals(1, log.reason.toInt()) // Blockage
    }

    @Test
    fun parseLogDataWithLowBatteryReason() {
        // Given - Failed due to low battery (reason=2)
        val hexData = "23C1AB64098E12D0077C0102"

        // When
        val log = LogInjectMealFail.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Low battery
    }

    @Test
    fun parseLogDataWithUserStopReason() {
        // Given - Failed due to user stop (reason=4)
        val hexData = "23C1AB64098E12D0077C0104"

        // When
        val log = LogInjectMealFail.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // User stop
    }

    @Test
    fun parseLogDataWithLunchTime() {
        // Given - Failed at lunch (time=2)
        val hexData = "23C1AB64098E12D0077C0201"

        // When
        val log = LogInjectMealFail.parse(hexData)

        // Then
        assertEquals(2, log.time.toInt()) // Lunch
    }

    @Test
    fun parseLogDataWithDinnerTime() {
        // Given - Failed at dinner (time=3)
        val hexData = "23C1AB64098E12D0077C0301"

        // When
        val log = LogInjectMealFail.parse(hexData)

        // Then
        assertEquals(3, log.time.toInt()) // Dinner
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB64098E12D0077C0101"
        val log = LogInjectMealFail.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(124, injectTime) // 124 minutes = 2 hours 4 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB64098E12D0077C0101"
        val log = LogInjectMealFail.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_MEAL_FAIL")
        assertContains(result, "LOG_KIND=${LogInjectMealFail.LOG_KIND.toInt()}")
        assertContains(result, "setAmount=")
        assertContains(result, "injectAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "time=")
        assertContains(result, "reason=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x09.toByte(), LogInjectMealFail.LOG_KIND)
    }
}
