package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogAlarmBlockTest {

    @Test
    fun parseValidLogDataWithInfoLevel() {
        // Given - Injection blocked alarm with INFO level
        // Format: timestamp(4) + typeAndKind(1) + alarmLevel(1) + ack(1) + amount(2) + reason(1) + batteryRemain(1)
        // alarmLevel: 1=INFO, ack: 1=OCCUR, amount: 500 = 5.0U, reason: 1=BASE
        val hexData = "23C1AB64290101F401011E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogAlarmBlock.LOG_KIND, log.kind)
        assertEquals(500, log.amount.toInt()) // 5.0U
        assertEquals(1, log.reason.toInt()) // BASE
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun parseLogDataWithWarningLevel() {
        // Given - WARNING level alarm (alarmLevel=2)
        val hexData = "23C1AB64290201F401011E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then - alarmLevel is parsed and stored
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithMajorLevel() {
        // Given - MAJOR level alarm (alarmLevel=3)
        val hexData = "23C1AB64290301F401011E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithCriticalLevel() {
        // Given - CRITICAL level alarm (alarmLevel=4)
        val hexData = "23C1AB64290401F401011E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithMealReason() {
        // Given - Blocked during meal bolus (reason=2)
        val hexData = "23C1AB64290101F401021E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Meal
    }

    @Test
    fun parseLogDataWithSnackReason() {
        // Given - Blocked during snack bolus (reason=3)
        val hexData = "23C1AB64290101F401031E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(3, log.reason.toInt()) // Snack
    }

    @Test
    fun parseLogDataWithSquareReason() {
        // Given - Blocked during square bolus (reason=4)
        val hexData = "23C1AB64290101F401041E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // Square
    }

    @Test
    fun parseLogDataWithDualReason() {
        // Given - Blocked during dual bolus (reason=5)
        val hexData = "23C1AB64290101F401051E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(5, log.reason.toInt()) // Dual
    }

    @Test
    fun parseLogDataWithTubeChangeReason() {
        // Given - Blocked during tube change (reason=6)
        val hexData = "23C1AB64290101F401061E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(6, log.reason.toInt()) // Tube change
    }

    @Test
    fun parseLogDataWithInsulinChangeReason() {
        // Given - Blocked during insulin change (reason=8)
        val hexData = "23C1AB64290101F401081E"

        // When
        val log = LogAlarmBlock.parse(hexData)

        // Then
        assertEquals(8, log.reason.toInt()) // Insulin change
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB64290101F401011E"
        val log = LogAlarmBlock.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_ALARM_BLOCK")
        assertContains(result, "LOG_KIND=${LogAlarmBlock.LOG_KIND.toInt()}")
        assertContains(result, "alarmLevel=")
        assertContains(result, "ack=")
        assertContains(result, "amount=")
        assertContains(result, "reason=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x29.toByte(), LogAlarmBlock.LOG_KIND)
    }
}
