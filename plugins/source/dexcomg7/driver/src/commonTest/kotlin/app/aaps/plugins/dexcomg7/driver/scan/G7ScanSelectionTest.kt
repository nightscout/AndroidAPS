package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class G7ScanSelectionTest {

    private val serial = "123456789"
    private val serialCrc = G7AdvSlot.expectedSerialCrc16(serial)!!
    private val otherCrc = serialCrc xor 0x00FF

    @Test
    fun `the scanned sensor is found among several although another one is louder`() {
        val neighbour = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -40, serialCrc16 = otherCrc)
        val target = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -85, serialCrc16 = serialCrc)
        val third = G7ScanResult("CC:CC:CC:CC:CC:CC", "DXCMCC", rssi = -55, serialCrc16 = null)

        assertEquals(target, G7ScanSelection.findSerialMatch(listOf(neighbour, target, third), serial))
    }

    @Test
    fun `two sensors with the same serial CRC are a question for the user`() {
        val first = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -50, serialCrc16 = serialCrc)
        val second = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -60, serialCrc16 = serialCrc)

        assertNull(G7ScanSelection.findSerialMatch(listOf(first, second), serial))
    }

    @Test
    fun `a lone sensor is not taken when it is not the scanned one or does not say`() {
        val wrong = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -45, serialCrc16 = otherCrc)
        val silent = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -45, serialCrc16 = null)

        assertNull(G7ScanSelection.findSerialMatch(listOf(wrong), serial))
        assertNull(G7ScanSelection.findSerialMatch(listOf(silent), serial))
    }

    @Test
    fun `a typed code has no serial and picks nothing`() {
        val only = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -45, serialCrc16 = serialCrc)

        assertNull(G7ScanSelection.findSerialMatch(listOf(only), serial = null))
    }
}
