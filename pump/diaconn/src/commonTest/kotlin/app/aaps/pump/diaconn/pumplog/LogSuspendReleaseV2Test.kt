package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogSuspendReleaseV2Test {

    @Test
    fun parseValidLogDataWithBasePattern() {
        // Given - Suspend release with Base pattern (patternType=1)
        // Format: timestamp(4) + typeAndKind(1) + batteryRemain(1) + patternType(1)
        val hexData = "23C1AB64045501"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogSuspendReleaseV2.LOG_KIND, log.kind)
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
        assertEquals("Base", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithLife1Pattern() {
        // Given - Life1 pattern (patternType=2)
        val hexData = "23C1AB64045502"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("Life1", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithLife2Pattern() {
        // Given - Life2 pattern (patternType=3)
        val hexData = "23C1AB64045503"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("Life2", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithLife3Pattern() {
        // Given - Life3 pattern (patternType=4)
        val hexData = "23C1AB64045504"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("Life3", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithDr1Pattern() {
        // Given - Dr1 pattern (patternType=5)
        val hexData = "23C1AB64045505"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("Dr1", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithDr2Pattern() {
        // Given - Dr2 pattern (patternType=6)
        val hexData = "23C1AB64045506"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("Dr2", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithUnknownPattern() {
        // Given - Unknown pattern (patternType=9)
        val hexData = "23C1AB64045509"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals("No Pattern", log.getBasalPattern())
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery
        val hexData = "23C1AB64041E01"

        // When
        val log = LogSuspendReleaseV2.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB64045501"
        val log = LogSuspendReleaseV2.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_SUSPEND_RELEASE_V2")
        assertContains(result, "LOG_KIND=${LogSuspendReleaseV2.LOG_KIND.toInt()}")
        assertContains(result, "batteryRemain=")
        assertContains(result, "patternType=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x04.toByte(), LogSuspendReleaseV2.LOG_KIND)
    }
}
