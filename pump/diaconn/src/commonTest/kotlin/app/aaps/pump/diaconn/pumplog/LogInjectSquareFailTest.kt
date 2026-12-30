package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectSquareFailTest {

    @Test
    fun parseValidLogDataWithBlockageReason() {
        // Given - Square bolus failed due to blockage (reason=1)
        // Format: timestamp(4) + typeAndKind(1) + injectAmount(2) + injectTime(1) + reason(1) + batteryRemain(1)
        // injectAmount: 1000 = 10.0U, injectTime: 120 minutes
        val hexData = "23C1AB640EE803780155"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectSquareFail.LOG_KIND, log.kind)
        assertEquals(1000, log.injectAmount.toInt()) // 10.0U
        assertEquals(1, log.reason.toInt()) // Blockage
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithLowBatteryReason() {
        // Given - Failed due to low battery (reason=2)
        val hexData = "23C1AB640EE803780255"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Low battery
    }

    @Test
    fun parseLogDataWithLowInsulinReason() {
        // Given - Failed due to low insulin (reason=3)
        val hexData = "23C1AB640EE803780355"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(3, log.reason.toInt()) // Low insulin
    }

    @Test
    fun parseLogDataWithUserStopReason() {
        // Given - Failed due to user stop (reason=4)
        val hexData = "23C1AB640EE803780455"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // User stop
    }

    @Test
    fun parseLogDataWithSystemResetReason() {
        // Given - Failed due to system reset (reason=5)
        val hexData = "23C1AB640EE803780555"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(5, log.reason.toInt()) // System reset
    }

    @Test
    fun parseLogDataWithOtherReason() {
        // Given - Failed due to other reason (reason=6)
        val hexData = "23C1AB640EE803780655"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(6, log.reason.toInt()) // Other
    }

    @Test
    fun parseLogDataWithEmergencyStopReason() {
        // Given - Failed due to emergency stop (reason=7)
        val hexData = "23C1AB640EE803780755"

        // When
        val log = LogInjectSquareFail.parse(hexData)

        // Then
        assertEquals(7, log.reason.toInt()) // Emergency stop
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB640EE803780155"
        val log = LogInjectSquareFail.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(120, injectTime) // 120 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640EE803780155"
        val log = LogInjectSquareFail.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_SQUARE_FAIL")
        assertContains(result, "LOG_KIND=${LogInjectSquareFail.LOG_KIND.toInt()}")
        assertContains(result, "injectAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "reason=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0E.toByte(), LogInjectSquareFail.LOG_KIND)
    }
}
