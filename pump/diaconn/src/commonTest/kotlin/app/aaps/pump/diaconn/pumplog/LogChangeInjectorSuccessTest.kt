package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogChangeInjectorSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - Injector change success with priming
        // Format: timestamp(4) + typeAndKind(1) + primeAmount(2) + remainAmount(2) + batteryRemain(1)
        // primeAmount: 500 = 5.0U, remainAmount: 15000 = 150.0U
        val hexData = "23C1AB641AF401983A55"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogChangeInjectorSuccess.LOG_KIND, log.kind)
        assertEquals(500, log.primeAmount.toInt()) // 5.0U for priming
        assertEquals(15000, log.remainAmount.toUShort().toInt()) // 150.0U remaining
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithSmallPrimeAmount() {
        // Given - Small prime amount (1.0U)
        val hexData = "23C1AB641A6400983A55"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertEquals(100, log.primeAmount.toInt()) // 1.0U
    }

    @Test
    fun parseLogDataWithLargePrimeAmount() {
        // Given - Large prime amount (10.0U)
        val hexData = "23C1AB641AE803983A55"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertEquals(1000, log.primeAmount.toInt()) // 10.0U
    }

    @Test
    fun parseLogDataWithLowRemaining() {
        // Given - Low insulin remaining (20.0U)
        val hexData = "23C1AB641AF401D00755"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertEquals(2000, log.remainAmount.toUShort().toInt()) // 20.0U remaining
    }

    @Test
    fun parseLogDataWithFullReservoir() {
        // Given - Full reservoir (300.0U)
        val hexData = "23C1AB641AF401307555"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertEquals(30000, log.remainAmount.toUShort().toInt()) // 300.0U remaining
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery level
        val hexData = "23C1AB641AF401983A14"

        // When
        val log = LogChangeInjectorSuccess.parse(hexData)

        // Then
        assertEquals(20, log.batteryRemain.toInt()) // 20% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB641AF401983A55"
        val log = LogChangeInjectorSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_CHANGE_INJECTOR_SUCCESS")
        assertContains(result, "LOG_KIND=${LogChangeInjectorSuccess.LOG_KIND.toInt()}")
        assertContains(result, "primeAmount=")
        assertContains(result, "remainAmount=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x1A.toByte(), LogChangeInjectorSuccess.LOG_KIND)
    }
}
