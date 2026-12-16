package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LogAlarmBatteryTest {

    @Test
    fun parseValidLogData() {
        // Given - battery alarm log
        // Format: timestamp(4) + typeAndKind(1) + alarmLevel(1) + ack(1) + batteryRemain(1)
        // alarmLevel: 1=INFO, 2=WARNING, 3=MAJOR, 4=CRITICAL
        // ack: 1=OCCUR, 2=STOP
        val hexData = "23C1AB642802011E"

        // When
        val log = LogAlarmBattery.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogAlarmBattery.LOG_KIND, log.kind)
        assertEquals(30, log.batteryRemain.toInt()) // 30%
    }

    @Test
    fun parseWarningLevel() {
        // Given - warning level battery alarm
        val hexData = "23C1AB6428020120"

        // When
        val log = LogAlarmBattery.parse(hexData)

        // Then
        assertTrue(log.batteryRemain.toInt() >= 0)
        assertTrue(log.batteryRemain.toInt() <= 100)
    }

    @Test
    fun parseCriticalLevel() {
        // Given - critical level battery alarm (5% remaining)
        val hexData = "23C1AB6428040105"

        // When
        val log = LogAlarmBattery.parse(hexData)

        // Then
        assertEquals(5, log.batteryRemain.toInt())
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB642802011E"
        val log = LogAlarmBattery.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_ALARM_BATTERY")
        assertContains(result, "LOG_KIND=${LogAlarmBattery.LOG_KIND.toInt()}")
        assertContains(result, "batteryRemain=30")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x28.toByte(), LogAlarmBattery.LOG_KIND)
    }
}
