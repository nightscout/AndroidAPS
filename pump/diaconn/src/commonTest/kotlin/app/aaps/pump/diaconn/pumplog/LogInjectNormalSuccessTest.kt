package app.aaps.pump.diaconn.pumplog

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LogInjectNormalSuccessTest {

    @Test
    fun parseValidLogData() {
        // Given - valid hex string representing a normal injection success log
        // Format: timestamp(4 bytes) + typeAndKind(1) + setAmount(2) + injectAmount(2) + injectTime(1) + batteryRemain(1)
        // timestamp: 0x64ABC123 (example)
        // typeAndKind: 0x0A (LOG_KIND)
        // setAmount: 4750 (47.5 units) = 0x128E in little endian: 8E 12
        // injectAmount: 4750 (47.5 units) = 0x128E in little endian: 8E 12
        // injectTime: 124 (124 minutes) = 0x7C
        // batteryRemain: 85 (85%) = 0x55
        val hexData = "23C1AB640A8E128E127C55"

        // When
        val log = LogInjectNormalSuccess.parse(hexData)

        // Then
        assertNotNull(log)
        assertEquals(hexData, log.data)
        assertEquals(LogInjectNormalSuccess.LOG_KIND, log.kind)
        assertEquals(4750, log.injectAmount.toInt())
        assertEquals(124, log.getInjectTime())
        assertEquals(85, log.batteryRemain.toInt())
    }

    @Test
    fun parseLogWithDifferentValues() {
        // Given - different bolus values
        // setAmount: 1000 (10.0 units) = 0x03E8 in little endian: E8 03
        // injectAmount: 950 (9.5 units) = 0x03B6 in little endian: B6 03
        // injectTime: 60 (60 minutes) = 0x3C
        // batteryRemain: 50 (50%) = 0x32
        val hexData = "23C1AB640AE803B6033C32"

        // When
        val log = LogInjectNormalSuccess.parse(hexData)

        // Then
        assertEquals(950, log.injectAmount.toInt())
        assertEquals(60, log.getInjectTime())
        assertEquals(50, log.batteryRemain.toInt())
    }

    @Test
    fun toStringContainsAllFields() {
        // Given
        val hexData = "23C1AB640A8E128E127C55"
        val log = LogInjectNormalSuccess.parse(hexData)

        // When
        val result = log.toString()

        // Then
        assertContains(result, "LOG_INJECT_NORMAL_SUCCESS")
        assertContains(result, "LOG_KIND=${LogInjectNormalSuccess.LOG_KIND.toInt()}")
        assertContains(result, "data='$hexData'")
        assertContains(result, "injectAmount=4750")
        assertContains(result, "injectTime=124")
        assertContains(result, "batteryRemain=85")
    }

    @Test
    fun logKindConstantIsCorrect() {
        // Then
        assertEquals(0x0A.toByte(), LogInjectNormalSuccess.LOG_KIND)
    }

    @Test
    fun parseExtractsTypeAndKindCorrectly() {
        // Given - typeAndKind byte with type in upper 2 bits and kind in lower 6 bits
        // Example: type=1 (01), kind=10 (001010) -> 01001010 = 0x4A
        val hexDataWithType = "23C1AB644A8E128E127C55"

        // When
        val log = LogInjectNormalSuccess.parse(hexDataWithType)

        // Then
        assertEquals(1, log.type.toInt()) // Upper 2 bits
        assertEquals(10, log.kind.toInt()) // Lower 6 bits
    }

    @Test
    fun injectTimeHandlesUnsignedByte() {
        // Given - inject time > 127 (tests unsigned byte handling)
        // injectTime: 200 = 0xC8
        val hexData = "23C1AB640A8E128E12C855"

        // When
        val log = LogInjectNormalSuccess.parse(hexData)

        // Then
        assertEquals(200, log.getInjectTime())
    }
}
