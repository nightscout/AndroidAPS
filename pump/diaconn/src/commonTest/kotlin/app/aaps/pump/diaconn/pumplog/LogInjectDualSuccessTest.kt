package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectDualSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - Dual bolus success: 25.5U normal + 10.0U square over 120 minutes
        // Format: timestamp(4) + typeAndKind(1) + injectNormAmount(2) + injectSquareAmount(2) + injectTime(1) + batteryRemain(1)
        // injectNormAmount: 2550 = 25.5U, injectSquareAmount: 1000 = 10.0U, injectTime: 120 minutes
        val hexData = "23C1AB6410F609E8037855"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectDualSuccess.LOG_KIND, log.kind)
        assertEquals(1000, log.injectSquareAmount.toInt()) // 10.0U square
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithShortDuration() {
        // Given - Dual bolus with 30 minute duration
        val hexData = "23C1AB6410F609E8031E55"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertEquals(30, log.getInjectTime()) // 30 minutes
    }

    @Test
    fun parseLogDataWithLongDuration() {
        // Given - Dual bolus with 4 hour (240 minute) duration
        val hexData = "23C1AB6410F609E803F055"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertEquals(240, log.getInjectTime()) // 240 minutes = 4 hours
    }

    @Test
    fun parseLogDataWithSmallDose() {
        // Given - Small dual bolus: 0.5U normal + 0.5U square
        val hexData = "23C1AB6410320032007855"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertEquals(50, log.injectSquareAmount.toInt()) // 0.5U
    }

    @Test
    fun parseLogDataWithLargeDose() {
        // Given - Large dual bolus: 50.0U normal + 30.0U square
        val hexData = "23C1AB64101388B80B7855"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertEquals(3000, log.injectSquareAmount.toInt()) // 30.0U
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Dual bolus with low battery
        val hexData = "23C1AB6410F609E8037814"

        // When
        val log = LogInjectDualSuccess.parse(hexData)

        // Then
        assertEquals(20, log.batteryRemain.toInt()) // 20% battery
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB6410F609E8037855"
        val log = LogInjectDualSuccess.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(120, injectTime) // 120 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB6410F609E8037855"
        val log = LogInjectDualSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_DUAL_SUCCESS")
        assertContains(result, "LOG_KIND=${LogInjectDualSuccess.LOG_KIND.toInt()}")
        assertContains(result, "injectNormAmount=")
        assertContains(result, "injectSquareAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x10.toByte(), LogInjectDualSuccess.LOG_KIND)
    }
}
