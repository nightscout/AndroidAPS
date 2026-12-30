package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogSetSquareInjectionTest {

    @Test
    fun parseValidLogData() {
        // Given - Square bolus setting/start
        // Format: timestamp(4) + typeAndKind(1) + setAmount(2) + injectTime(1) + batteryRemain(1)
        // setAmount: 1000 = 10.0U, injectTime: 12 (120 minutes)
        val hexData = "23C1AB640CE8030C55"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogSetSquareInjection.LOG_KIND, log.kind)
        assertEquals(1000, log.setAmount.toInt()) // 10.0U
        assertEquals(12, log.getInjectTime()) // 12 * 10 min = 120 minutes
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithShortDuration() {
        // Given - Short duration (1 * 10min = 10 minutes)
        val hexData = "23C1AB640CE8030155"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(1, log.getInjectTime()) // 10 minutes
    }

    @Test
    fun parseLogDataWithLongDuration() {
        // Given - Long duration (30 * 10min = 300 minutes = 5 hours)
        val hexData = "23C1AB640CE8031E55"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(30, log.getInjectTime()) // 300 minutes
    }

    @Test
    fun parseLogDataWithSmallDose() {
        // Given - Small square bolus (0.5U)
        val hexData = "23C1AB640C32000C55"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(50, log.setAmount.toInt()) // 0.5U
    }

    @Test
    fun parseLogDataWithLargeDose() {
        // Given - Large square bolus (50.0U)
        val hexData = "23C1AB640C88130C55"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(5000, log.setAmount.toInt()) // 50.0U
    }

    @Test
    fun parseLogDataWithMidDuration() {
        // Given - Mid duration (18 * 10min = 180 minutes = 3 hours)
        val hexData = "23C1AB640CE8031255"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(18, log.getInjectTime()) // 180 minutes
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery
        val hexData = "23C1AB640CE8030C1E"

        // When
        val log = LogSetSquareInjection.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB640CE8030C55"
        val log = LogSetSquareInjection.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(12, injectTime) // 120 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640CE8030C55"
        val log = LogSetSquareInjection.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_SET_SQUARE_INJECTION")
        assertContains(result, "LOG_KIND=${LogSetSquareInjection.LOG_KIND.toInt()}")
        assertContains(result, "setAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0C.toByte(), LogSetSquareInjection.LOG_KIND)
    }
}
