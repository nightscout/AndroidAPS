package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectionDualNormalTest {

    @Test
    fun parseValidLogData() {
        // Given - Dual normal portion completion
        // Format: timestamp(4) + typeAndKind(1) + setAmount(2) + injectAmount(2) + injectTime(1) + batteryRemain(1)
        // setAmount: 500 = 5.0U, injectAmount: 500 = 5.0U, injectTime: 5 minutes
        val hexData = "23C1AB6435F401F4010555"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectionDualNormal.LOG_KIND, log.kind)
        assertEquals(500, log.injectAmount.toInt()) // 5.0U injected
        assertEquals(5, log.getInjectTime()) // 5 minutes
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithSmallDose() {
        // Given - Small normal portion (1.0U)
        val hexData = "23C1AB6435640064000555"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertEquals(100, log.injectAmount.toInt()) // 1.0U
    }

    @Test
    fun parseLogDataWithLargeDose() {
        // Given - Large normal portion (30.0U)
        val hexData = "23C1AB6435B80BB80B0555"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertEquals(3000, log.injectAmount.toInt()) // 30.0U
    }

    @Test
    fun parseLogDataWithShortDuration() {
        // Given - Short injection duration (1 minute)
        val hexData = "23C1AB6435F401F4010155"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertEquals(1, log.getInjectTime()) // 1 minute
    }

    @Test
    fun parseLogDataWithLongDuration() {
        // Given - Long injection duration (30 minutes)
        val hexData = "23C1AB6435F401F4011E55"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertEquals(30, log.getInjectTime()) // 30 minutes
    }

    @Test
    fun parseLogDataWithPartialInjection() {
        // Given - Partial injection (set 10.0U, injected 7.5U)
        val hexData = "23C1AB6435E803EE020555"

        // When
        val log = LogInjectionDualNormal.parse(hexData)

        // Then
        assertEquals(750, log.injectAmount.toInt()) // 7.5U actually injected
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB6435F401F401F055"
        val log = LogInjectionDualNormal.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(240, injectTime) // 240 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB6435F401F4010555"
        val log = LogInjectionDualNormal.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECTION_DUAL_NORMAL")
        assertContains(result, "LOG_KIND=${LogInjectionDualNormal.LOG_KIND.toInt()}")
        assertContains(result, "setAmount=")
        assertContains(result, "injectAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x35.toByte(), LogInjectionDualNormal.LOG_KIND)
    }
}
