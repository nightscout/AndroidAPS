package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectNormalFailTest {

    @Test
    fun parseValidLogDataWithBlockageReason() {
        // Given - Normal bolus failed due to blockage (reason=1)
        // Format: timestamp(4) + typeAndKind(1) + setAmount(2) + injectAmount(2) + injectTime(1) + reason(1) + batteryRemain(1)
        // setAmount: 5000 = 50.0U, injectAmount: 2500 = 25.0U actually injected
        val hexData = "23C1AB640B8813C4097C0155"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectNormalFail.LOG_KIND, log.kind)
        assertEquals(2500, log.injectAmount.toInt()) // 25.0U actually injected
        assertEquals(1, log.reason.toInt()) // Blockage
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithLowBatteryReason() {
        // Given - Failed due to low battery (reason=2)
        val hexData = "23C1AB640B8813C4097C0255"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Low battery
    }

    @Test
    fun parseLogDataWithLowInsulinReason() {
        // Given - Failed due to low insulin (reason=3)
        val hexData = "23C1AB640B8813C4097C0355"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(3, log.reason.toInt()) // Low insulin
    }

    @Test
    fun parseLogDataWithUserStopReason() {
        // Given - Failed due to user stop (reason=4)
        val hexData = "23C1AB640B8813C4097C0455"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // User stop
    }

    @Test
    fun parseLogDataWithSystemResetReason() {
        // Given - Failed due to system reset (reason=5)
        val hexData = "23C1AB640B8813C4097C0555"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(5, log.reason.toInt()) // System reset
    }

    @Test
    fun parseLogDataWithOtherReason() {
        // Given - Failed due to other reason (reason=6)
        val hexData = "23C1AB640B8813C4097C0655"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(6, log.reason.toInt()) // Other
    }

    @Test
    fun parseLogDataWithEmergencyStopReason() {
        // Given - Failed due to emergency stop (reason=7)
        val hexData = "23C1AB640B8813C4097C0755"

        // When
        val log = LogInjectNormalFail.parse(hexData)

        // Then
        assertEquals(7, log.reason.toInt()) // Emergency stop
    }

    @Test
    fun getInjectTimeShouldReturnUnsignedValue() {
        // Given
        val hexData = "23C1AB640B8813C4097C0155"
        val log = LogInjectNormalFail.parse(hexData)

        // When
        val injectTime = log.getInjectTime()

        // Then
        assertEquals(124, injectTime) // 124 minutes = 2 hours 4 minutes
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640B8813C4097C0155"
        val log = LogInjectNormalFail.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_NORMAL_FAIL")
        assertContains(result, "LOG_KIND=${LogInjectNormalFail.LOG_KIND.toInt()}")
        assertContains(result, "setAmount=")
        assertContains(result, "injectAmount=")
        assertContains(result, "injectTime=")
        assertContains(result, "reason=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0B.toByte(), LogInjectNormalFail.LOG_KIND)
    }
}
