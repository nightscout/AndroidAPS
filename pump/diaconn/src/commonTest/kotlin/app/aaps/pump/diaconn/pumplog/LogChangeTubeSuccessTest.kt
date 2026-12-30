package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogChangeTubeSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - Tube change success with priming
        // Format: timestamp(4) + typeAndKind(1) + primeAmount(2) + remainAmount(2) + batteryRemain(1)
        // primeAmount: 1500 = 15.0U, remainAmount: 13500 = 135.0U
        val hexData = "23C1AB6418DC05BC3455"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogChangeTubeSuccess.LOG_KIND, log.kind)
        assertEquals(1500, log.primeAmount.toInt()) // 15.0U for priming
        assertEquals(13500, log.remainAmount.toUShort().toInt()) // 135.0U remaining
        assertEquals(85, log.batteryRemain.toInt()) // 85% battery
    }

    @Test
    fun parseLogDataWithSmallPrimeAmount() {
        // Given - Small prime amount (5.0U)
        val hexData = "23C1AB6418F401BC3455"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertEquals(500, log.primeAmount.toInt()) // 5.0U
    }

    @Test
    fun parseLogDataWithLargePrimeAmount() {
        // Given - Large prime amount (25.0U)
        val hexData = "23C1AB6418C409BC3455"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertEquals(2500, log.primeAmount.toInt()) // 25.0U
    }

    @Test
    fun parseLogDataWithLowRemaining() {
        // Given - Low insulin remaining (50.0U)
        val hexData = "23C1AB6418DC05881355"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertEquals(5000, log.remainAmount.toUShort().toInt()) // 50.0U remaining
    }

    @Test
    fun parseLogDataWithFullReservoir() {
        // Given - Full reservoir (285.0U after 15U prime)
        val hexData = "23C1AB6418DC05546F55"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertEquals(28500, log.remainAmount.toUShort().toInt()) // 285.0U remaining
    }

    @Test
    fun parseLogDataWithLowBattery() {
        // Given - Low battery level
        val hexData = "23C1AB6418DC05BC341E"

        // When
        val log = LogChangeTubeSuccess.parse(hexData)

        // Then
        assertEquals(30, log.batteryRemain.toInt()) // 30% battery
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB6418DC05BC3455"
        val log = LogChangeTubeSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_CHANGE_TUBE_SUCCESS")
        assertContains(result, "LOG_KIND=${LogChangeTubeSuccess.LOG_KIND.toInt()}")
        assertContains(result, "primeAmount=")
        assertContains(result, "remainAmount=")
        assertContains(result, "batteryRemain=")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x18.toByte(), LogChangeTubeSuccess.LOG_KIND)
    }
}
