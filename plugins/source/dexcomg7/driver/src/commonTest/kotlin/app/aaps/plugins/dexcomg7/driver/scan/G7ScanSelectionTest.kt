package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class G7ScanSelectionTest {

    private val serial = "123456789"
    private val serialCrc = G7AdvSlot.expectedSerialCrc16(serial)!!
    private val otherCrc = serialCrc xor 0x00FF

    @Test
    fun `autoSelect picks the unique CRC-matched sensor among multiple nearby sensors`() {
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408", serial = serial))
        val neighbour = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -40, serialCrc16 = otherCrc)
        val target = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -85, serialCrc16 = serialCrc)
        val third = G7ScanResult("CC:CC:CC:CC:CC:CC", "DXCMCC", rssi = -55, serialCrc16 = null)

        val picked = G7ScanSelection.autoSelect(listOf(neighbour, target, third), hint)
        assertEquals(target, picked)
    }

    @Test
    fun `autoSelect returns null when two sensors collide on the same serial CRC`() {
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408", serial = serial))
        val first = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -50, serialCrc16 = serialCrc)
        val second = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -60, serialCrc16 = serialCrc)

        assertNull(G7ScanSelection.findSerialMatch(listOf(first, second), serial))
        assertNull(G7ScanSelection.autoSelect(listOf(first, second), hint))
    }

    @Test
    fun `autoSelect refuses a lone sensor whose CRC proves it is not the scanned barcode`() {
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408", serial = serial))
        val wrong = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -45, serialCrc16 = otherCrc)

        assertNull(G7ScanSelection.autoSelect(listOf(wrong), hint))
    }

    @Test
    fun `autoSelect still selects a lone sensor with no manufacturer CRC data`() {
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408", serial = serial))
        val legacy = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -45, serialCrc16 = null)

        assertEquals(legacy, G7ScanSelection.autoSelect(listOf(legacy), hint))
    }

    @Test
    fun `without a serial manual entry keeps single-hit and multi-hit rules`() {
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408"))
        val a = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -45, serialCrc16 = serialCrc)
        val b = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -60, serialCrc16 = otherCrc)

        assertEquals(a, G7ScanSelection.autoSelect(listOf(a), hint))
        assertNull(G7ScanSelection.autoSelect(listOf(a, b), hint))
    }
}
