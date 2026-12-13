package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectSquareSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - Square bolus success: 10.0U over 120 minutes
        // Format: timestamp(4) + typeAndKind(1) + injectAmount(2) + injectTime(1) + batteryRemain(1)
        // injectAmount: 1000 = 10.0U, injectTime: 120 minutes
        val hexData = "23C1AB640DE8037855"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectSquareSuccess.LOG_KIND, log.kind)
        assertEquals(120, log.getInjectTime()) // 120 minutes
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithShortDuration() {
        // Given - Square bolus with 30 minute duration
        val hexData = "23C1AB640DE8031E55"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertEquals(30, log.getInjectTime()) // 30 minutes
    }

    @Test
    fun parseLogDataWithLongDuration() {
        // Given - Square bolus with 8 hour (480 minute) duration
        val hexData = "23C1AB640DE803E055"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertEquals(224, log.getInjectTime()) // 224 minutes
    }

    @Test
    fun parseLogDataWithSmallDose() {
        // Given - Small square bolus: 0.5U
        val hexData = "23C1AB640D32007855"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertEquals(120, log.getInjectTime()) // 120 minutes
    }

    @Test
    fun parseLogDataWithLargeDose() {
        // Given - Large square bolus: 50.0U
        val hexData = "23C1AB640D88137855"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertEquals(120, log.getInjectTime()) // 120 minutes
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Square bolus with low battery
        val hexData = "23C1AB640DE803781E"

        // When
        val log = LogInjectSquareSuccess.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB640DE803F055"
        val log = LogInjectSquareSuccess.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(240, injectTime) // 240 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640DE8037855"
        val log = LogInjectSquareSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_SQUARE_SUCCESS")
        assertContains(result, "LOG_KIND=${LogInjectSquareSuccess.LOG_KIND.toInt()}")
        assertContains(result, "injectAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0D.toByte(), LogInjectSquareSuccess.LOG_KIND)
    }
}
