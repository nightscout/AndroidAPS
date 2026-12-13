package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogSetDualInjectionTest {

    @Test
    fun parseValidLogData() {
        // Given - Dual bolus setting/start
        // Format: timestamp(4) + typeAndKind(1) + setNormAmount(2) + setSquareAmount(2) + injectTime(1) + batteryRemain(1)
        // setNormAmount: 500 = 5.0U, setSquareAmount: 1000 = 10.0U, injectTime: 12 (120 minutes)
        val hexData = "23C1AB640FF401E8030C55"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogSetDualInjection.LOG_KIND, log.kind)
        assertEquals(1000, log.setSquareAmount.toInt()) // 10.0U square
        assertEquals(12, log.getInjectTime()) // 12 * 10 min = 120 minutes
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithShortDuration() {
        // Given - Short duration (1 * 10min = 10 minutes)
        val hexData = "23C1AB640FF401E8030155"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertEquals(1, log.getInjectTime()) // 10 minutes
    }

    @Test
    fun parseLogDataWithLongDuration() {
        // Given - Long duration (30 * 10min = 300 minutes = 5 hours)
        val hexData = "23C1AB640FF401E8031E55"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertEquals(30, log.getInjectTime()) // 300 minutes
    }

    @Test
    fun parseLogDataWithSmallDose() {
        // Given - Small dual bolus (0.5U + 1.0U)
        val hexData = "23C1AB640F320064000655"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertEquals(100, log.setSquareAmount.toInt()) // 1.0U square
    }

    @Test
    fun parseLogDataWithLargeDose() {
        // Given - Large dual bolus (30.0U + 20.0U)
        val hexData = "23C1AB640FB80BD0071855"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertEquals(2000, log.setSquareAmount.toInt()) // 20.0U square
    }

    @Test
    fun parseLogDataWithMidDuration() {
        // Given - Mid duration (18 * 10min = 180 minutes = 3 hours)
        val hexData = "23C1AB640FF401E8031255"

        // When
        val log = LogSetDualInjection.parse(hexData)

        // Then
        assertEquals(18, log.getInjectTime()) // 180 minutes
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB640FF401E8030C55"
        val log = LogSetDualInjection.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(12, injectTime) // 120 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640FF401E8030C55"
        val log = LogSetDualInjection.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_SET_DUAL_INJECTION")
        assertContains(result, "LOG_KIND=${LogSetDualInjection.LOG_KIND.toInt()}")
        assertContains(result, "setNormAmount=")
        assertContains(result, "setSquareAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0F.toByte(), LogSetDualInjection.LOG_KIND)
    }
}
