package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogAlarmShortAgeTest {

    @Test
    fun parseValidLogDataWithInfoLevel() {
        // Given - Insulin shortage alarm with INFO level
        // Format: timestamp(4) + typeAndKind(1) + alarmLevel(1) + ack(1) + remain(1) + batteryRemain(1)
        // alarmLevel: 1=INFO, ack: 1=OCCUR, remain: 50U
        val hexData = "23C1AB642A0101321E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogAlarmShortAge.LOG_KIND, log.kind)
        assertEquals(50, log.remain.toInt()) // 50U insulin remaining
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun parseLogDataWithWarningLevel() {
        // Given - WARNING level alarm (alarmLevel=2)
        val hexData = "23C1AB642A0201321E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithMajorLevel() {
        // Given - MAJOR level alarm (alarmLevel=3)
        val hexData = "23C1AB642A0301321E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithCriticalLevel() {
        // Given - CRITICAL level alarm (alarmLevel=4)
        val hexData = "23C1AB642A0401321E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun parseLogDataWithLowRemaining() {
        // Given - Very low insulin remaining (10U)
        val hexData = "23C1AB642A01010A1E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertEquals(10, log.remain.toInt()) // 10U remaining
    }

    @Test
    fun parseLogDataWithHighRemaining() {
        // Given - High insulin remaining (100U)
        val hexData = "23C1AB642A0101641E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertEquals(100, log.remain.toInt()) // 100U remaining
    }

    @Test
    fun parseLogDataWithStopAck() {
        // Given - Alarm stopped (ack=2)
        val hexData = "23C1AB642A0102321E"

        // When
        val log = LogAlarmShortAge.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB642A0101321E"
        val log = LogAlarmShortAge.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_ALARM_SHORTAGE")
        assertContains(result, "LOG_KIND=${LogAlarmShortAge.LOG_KIND.toInt()}")
        assertContains(result, "alarmLevel=")
        assertContains(result, "ack=")
        assertContains(result, "remain=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x2A.toByte(), LogAlarmShortAge.LOG_KIND)
    }
}
