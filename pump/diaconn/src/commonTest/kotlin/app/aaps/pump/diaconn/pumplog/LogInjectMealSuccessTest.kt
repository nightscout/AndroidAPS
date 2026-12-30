package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectMealSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - meal bolus success log
        // Format: timestamp(4) + typeAndKind(1) + setAmount(2) + injectAmount(2) + injectTime(1) + time(1=breakfast) + batteryRemain(1)
        val hexData = "23C1AB64088E128E127C0155"

        // When
        val log = LogInjectMealSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectMealSuccess.LOG_KIND, log.kind)
        assertEquals(4750, log.injectAmount.toInt()) // 47.5U
        assertEquals(124, log.getInjectTime()) // 124 minutes
        assertEquals(1, log.time.toInt()) // Breakfast
        assertEquals(85, log.batteryRemain.toInt())
    }

    @Test
    fun parseLogWithLunchTime() {
        // Given - lunch time (time=2)
        val hexData = "23C1AB6408E803B6033C0232"

        // When
        val log = LogInjectMealSuccess.parse(hexData)

        // Then
        assertEquals(2, log.time.toInt()) // Lunch
    }

    @Test
    fun parseLogWithDinnerTime() {
        // Given - dinner time (time=3)
        val hexData = "23C1AB6408E803B6033C0332"

        // When
        val log = LogInjectMealSuccess.parse(hexData)

        // Then
        assertEquals(3, log.time.toInt()) // Dinner
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB64088E128E127C0155"
        val log = LogInjectMealSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_MEAL_SUCCESS")
        assertContains(result, "LOG_KIND=${LogInjectMealSuccess.LOG_KIND.toInt()}")
        assertContains(result, "injectAmount=4750")
        assertContains(result, "injectTime=124")
        assertContains(result, "time=1")
        assertContains(result, "batteryRemain=85")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x08.toByte(), LogInjectMealSuccess.LOG_KIND)
    }
}
