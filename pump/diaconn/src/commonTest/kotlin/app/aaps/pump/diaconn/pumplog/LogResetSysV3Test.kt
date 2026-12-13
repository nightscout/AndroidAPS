package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogResetSysV3Test {

    @Test
    fun parseValidLogDataWithFactoryReset() {
        // Given - System reset after factory reset (reason=1)
        // Format: timestamp(4) + typeAndKind(1) + batteryRemain(1) + reason(1) + rcon1(2) + rcon2(2)
        val hexData = "23C1AB6401550112345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogResetSysV3.LOG_KIND, log.kind)
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
        assertEquals(1, log.reason.toInt()) // Factory reset
    }

    @Test
    fun parseLogDataWithEmergencyStopRelease() {
        // Given - Reset after emergency stop release (reason=2)
        val hexData = "23C1AB6401550212345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertEquals(2, log.reason.toInt()) // Emergency stop release
    }

    @Test
    fun parseLogDataWithBatteryChange() {
        // Given - Reset after user battery change (reason=3)
        val hexData = "23C1AB6401550312345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertEquals(3, log.reason.toInt()) // Battery change
    }

    @Test
    fun parseLogDataWithCalibration() {
        // Given - Reset after calibration (reason=4)
        val hexData = "23C1AB6401550412345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertEquals(4, log.reason.toInt()) // Calibration
    }

    @Test
    fun parseLogDataWithUnexpectedReset() {
        // Given - Unexpected system reset (reason=9)
        val hexData = "23C1AB6401550912345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertEquals(9, log.reason.toInt()) // Unexpected reset
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery
        val hexData = "23C1AB64011E0112345678"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun parseLogDataWithDifferentRconValues() {
        // Given - Different RCON values
        val hexData = "23C1AB64015501AABBCCDD"

        // When
        val log = LogResetSysV3.parse(hexData)

        // Then
        assertNotNull(log)
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB6401550112345678"
        val log = LogResetSysV3.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_RESET_SYS_V3")
        assertContains(result, "LOG_KIND=${LogResetSysV3.LOG_KIND.toInt()}")
        assertContains(result, "batteryRemain=")
        assertContains(result, "reason=")
        assertContains(result, "rcon1=")
        assertContains(result, "rcon2=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x01.toByte(), LogResetSysV3.LOG_KIND)
    }
}
