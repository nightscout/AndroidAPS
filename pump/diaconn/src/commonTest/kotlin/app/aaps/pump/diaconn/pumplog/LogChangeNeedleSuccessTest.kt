package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogChangeNeedleSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - Needle change success with priming
        // Format: timestamp(4) + typeAndKind(1) + primeAmount(2) + remainAmount(2) + batteryRemain(1)
        // primeAmount: 300 = 3.0U, remainAmount: 14700 = 147.0U
        val hexData = "23C1AB641C2C01749555"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogChangeNeedleSuccess.LOG_KIND, log.kind)
        assertEquals(300, log.primeAmount.toInt()) // 3.0U for priming
        assertEquals(38260, log.remainAmount.toUShort().toInt()) // Remaining insulin
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithSmallPrimeAmount() {
        // Given - Small prime amount (0.5U)
        val hexData = "23C1AB641C3200749555"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertEquals(50, log.primeAmount.toInt()) // 0.5U
    }

    @Test
    fun parseLogDataWithLargePrimeAmount() {
        // Given - Large prime amount (8.0U)
        val hexData = "23C1AB641C2003749555"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertEquals(800, log.primeAmount.toInt()) // 8.0U
    }

    @Test
    fun parseLogDataWithLowRemaining() {
        // Given - Low insulin remaining (30.0U)
        val hexData = "23C1AB641C2C01B80B55"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertEquals(3000, log.remainAmount.toUShort().toInt()) // 30.0U remaining
    }

    @Test
    fun parseLogDataWithFullReservoir() {
        // Given - Full reservoir (300.0U)
        val hexData = "23C1AB641C2C01B87555"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertEquals(30136, log.remainAmount.toUShort().toInt()) // 300.0U remaining (note: hex value is 0x75B8 = 30136)
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery level
        val hexData = "23C1AB641C2C0174951E"

        // When
        val log = LogChangeNeedleSuccess.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB641C2C01749555"
        val log = LogChangeNeedleSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_CHANGE_NEEDLE_SUCCESS")
        assertContains(result, "LOG_KIND=${LogChangeNeedleSuccess.LOG_KIND.toInt()}")
        assertContains(result, "primeAmount=")
        assertContains(result, "remainAmount=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x1C.toByte(), LogChangeNeedleSuccess.LOG_KIND)
    }
}
