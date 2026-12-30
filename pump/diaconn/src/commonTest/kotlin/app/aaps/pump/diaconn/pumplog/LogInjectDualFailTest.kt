package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectDualFailTest {

    @Test
    fun parseValidLogDataWithBlockageReason() {
        // Given - Dual bolus failed due to blockage (reason=1)
        // Format: timestamp(4) + typeAndKind(1) + injectNormAmount(2) + injectSquareAmount(2) + injectTime(1) + reason(1) + batteryRemain(1)
        // injectNormAmount: 2550 = 25.5U, injectSquareAmount: 1000 = 10.0U
        val hexData = "23C1AB6411F609E803780155"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectDualFail.LOG_KIND, log.kind)
        assertEquals(2550, log.injectNormAmount.toInt()) // 25.5U normal
        assertEquals(1000, log.injectSquareAmount.toInt()) // 10.0U square
        assertEquals(1, log.reason.toInt()) // Blockage
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithLowBatteryReason() {
        // Given - Failed due to low battery (reason=2)
        val hexData = "23C1AB6411F609E803780255"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Low battery
    }

    @Test
    fun parseLogDataWithLowInsulinReason() {
        // Given - Failed due to low insulin (reason=3)
        val hexData = "23C1AB6411F609E803780355"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertEquals(3, log.reason.toInt()) // Low insulin
    }

    @Test
    fun parseLogDataWithUserStopReason() {
        // Given - Failed due to user stop (reason=4)
        val hexData = "23C1AB6411F609E803780455"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // User stop
    }

    @Test
    fun parseLogDataWithSystemResetReason() {
        // Given - Failed due to system reset (reason=5)
        val hexData = "23C1AB6411F609E803780555"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertEquals(5, log.reason.toInt()) // System reset
    }

    @Test
    fun parseLogDataWithEmergencyStopReason() {
        // Given - Failed due to emergency stop (reason=7)
        val hexData = "23C1AB6411F609E803780755"

        // When
        val log = LogInjectDualFail.parse(hexData)

        // Then
        assertEquals(7, log.reason.toInt()) // Emergency stop
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB6411F609E803780155"
        val log = LogInjectDualFail.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(120, injectTime) // 120 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB6411F609E803780155"
        val log = LogInjectDualFail.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_DUAL_FAIL")
        assertContains(result, "LOG_KIND=${LogInjectDualFail.LOG_KIND.toInt()}")
        assertContains(result, "injectNormAmount=")
        assertContains(result, "injectSquareAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "reason=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x11.toByte(), LogInjectDualFail.LOG_KIND)
    }
}
