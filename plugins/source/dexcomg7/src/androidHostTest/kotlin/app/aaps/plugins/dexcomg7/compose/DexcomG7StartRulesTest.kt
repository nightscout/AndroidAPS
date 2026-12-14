package app.aaps.plugins.dexcomg7.compose

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sensor start screen's own decisions.
 *
 * What a scan row draws, and which sensor is offered first.
 */
class DexcomG7StartRulesTest {

    private fun hit(address: String, name: String? = null, rssi: Int = -70) =
        G7ScanResult(address = address, name = name, rssi = rssi)

    private fun stored(mac: String?, pin: String = "1234", serial: String? = "ABCD") =
        G7StoredSession(
            identity = G7SensorIdentity(pin = pin, serial = serial),
            lastMac = mac,
        )

    // ------------ codeEntry(): what the code field shows ------------

    /** A whole applicator code: 01 + GTIN, 21 + serial, 240 + the 4-digit code. */
    private val applicatorCode = "\u001d010123456789012321ABCD12345678\u001d2401234"

    @Test
    fun `a scanned applicator code shows only its four digits and keeps the serial`() {
        val entry = DexcomG7StartRules.codeEntry(applicatorCode, scanned = null)
        assertEquals("1234", entry.shown)
        assertEquals("1234", entry.identity?.pin)
        assertEquals("ABCD12345678", entry.identity?.serial)
    }

    @Test
    fun `the same four digits keep the scanned serial`() {
        val scanned = DexcomG7StartRules.codeEntry(applicatorCode, scanned = null).identity
        val entry = DexcomG7StartRules.codeEntry("1234", scanned)
        assertEquals("1234", entry.shown)
        assertEquals("ABCD12345678", entry.identity?.serial)
    }

    @Test
    fun `other digits are another sensor and carry no serial`() {
        val scanned = DexcomG7StartRules.codeEntry(applicatorCode, scanned = null).identity
        val entry = DexcomG7StartRules.codeEntry("5678", scanned)
        assertEquals("5678", entry.shown)
        assertEquals("5678", entry.identity?.pin)
        assertEquals(null, entry.identity?.serial)
    }

    @Test
    fun `a code that is not complete yet is shown as typed and gives no identity`() {
        val entry = DexcomG7StartRules.codeEntry("12", scanned = null)
        assertEquals("12", entry.shown)
        assertEquals(null, entry.identity)
    }

    // ------------ signalBars(): what the row draws ------------

    @Test
    fun `a stored sensor with no live sighting draws no bars`() {
        assertEquals(0, DexcomG7StartRules.signalBars(0))
    }

    @Test
    fun `a strong signal draws four bars and a weak one draws one`() {
        assertEquals(4, DexcomG7StartRules.signalBars(-55))
        assertEquals(4, DexcomG7StartRules.signalBars(-60))
        assertEquals(3, DexcomG7StartRules.signalBars(-61))
        assertEquals(3, DexcomG7StartRules.signalBars(-70))
        assertEquals(2, DexcomG7StartRules.signalBars(-71))
        assertEquals(2, DexcomG7StartRules.signalBars(-80))
        assertEquals(1, DexcomG7StartRules.signalBars(-81))
        assertEquals(1, DexcomG7StartRules.signalBars(-110))
    }

    // ------------ rank(): the order the list is drawn in ------------

    @Test
    fun `the stored sensor is offered before a stronger neighbour`() {
        val neighbour = hit("AA:AA:AA:AA:AA:AA", name = "DXCM00", rssi = -40)
        val mine = hit("BB:BB:BB:BB:BB:BB", name = "DXCM11", rssi = -85)
        val ranked = DexcomG7StartRules.rank(
            listOf(neighbour, mine),
            stored(mac = "BB:BB:BB:BB:BB:BB"),
        )
        assertEquals(mine.address, ranked.first().address)
    }

    @Test
    fun `without a hint the stronger signal comes first`() {
        val far = hit("AA:AA:AA:AA:AA:AA", name = "DXCM00", rssi = -85)
        val near = hit("BB:BB:BB:BB:BB:BB", name = "DXCM11", rssi = -45)
        val ranked = DexcomG7StartRules.rank(listOf(far, near), hint = null)
        assertEquals(near.address, ranked.first().address)
    }

    @Test
    fun `ranking keeps every sensor it was given`() {
        val devices = listOf(hit("AA:AA:AA:AA:AA:AA"), hit("BB:BB:BB:BB:BB:BB"), hit("CC:CC:CC:CC:CC:CC"))
        val ranked = DexcomG7StartRules.rank(devices, stored(mac = "CC:CC:CC:CC:CC:CC"))
        assertEquals(devices.map { it.address }.toSet(), ranked.map { it.address }.toSet())
    }

    @Test
    fun `a free sensor is offered before one another phone holds`() {
        val heldNear = G7ScanResult(address = "AA:AA:AA:AA:AA:AA", name = "DX02aa", rssi = -40, phoneSlotHeld = true)
        val freeFar = G7ScanResult(address = "BB:BB:BB:BB:BB:BB", name = "DX02bb", rssi = -90, phoneSlotHeld = false)
        val ranked = DexcomG7StartRules.rank(listOf(heldNear, freeFar), hint = null)
        assertEquals(freeFar.address, ranked.first().address)
    }

    @Test
    fun `the stored sensor stays first even when its slot is held`() {
        val mine = G7ScanResult(address = "AA:AA:AA:AA:AA:AA", name = null, rssi = -90, phoneSlotHeld = true)
        val other = G7ScanResult(address = "BB:BB:BB:BB:BB:BB", name = null, rssi = -40, phoneSlotHeld = false)
        val ranked = DexcomG7StartRules.rank(listOf(other, mine), stored(mac = "AA:AA:AA:AA:AA:AA"))
        assertEquals(mine.address, ranked.first().address)
    }

    @Test
    fun `the held label is shown for another sensor and not for the stored one`() {
        val held = G7ScanResult(address = "AA:AA:AA:AA:AA:AA", name = null, rssi = -60, phoneSlotHeld = true)
        assertTrue(DexcomG7StartRules.showsSlotHeld(held, storedMac = null))
        assertTrue(DexcomG7StartRules.showsSlotHeld(held, storedMac = "BB:BB:BB:BB:BB:BB"))
        assertFalse(DexcomG7StartRules.showsSlotHeld(held, storedMac = "aa:aa:aa:aa:aa:aa"))
        assertFalse(DexcomG7StartRules.showsSlotHeld(held.copy(phoneSlotHeld = null), storedMac = null))
    }

    // ------------ adoptsAnotherSensor(): when the screen asks before overwriting ------------

    @Test
    fun `an empty slot adopts without a question`() {
        assertFalse(DexcomG7StartRules.adoptsAnotherSensor(storedMac = null, address = "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `the same sensor in different letter case is not another sensor`() {
        assertFalse(
            DexcomG7StartRules.adoptsAnotherSensor(
                storedMac = "aa:bb:cc:dd:ee:ff",
                address = "AA:BB:CC:DD:EE:FF",
            ),
        )
    }

    @Test
    fun `a different MAC in the slot is another sensor`() {
        assertTrue(
            DexcomG7StartRules.adoptsAnotherSensor(
                storedMac = "AA:BB:CC:DD:EE:FF",
                address = "11:22:33:44:55:66",
            ),
        )
    }

    // ------------ barcode CRC matching & autoConnectTarget() ------------

    @Test
    fun `barcode CRC match ranks first and triggers autoConnectTarget only when armed`() {
        val identity = G7SensorIdentity(pin = "8408", serial = "123456789")
        val targetCrc = G7AdvSlot.expectedSerialCrc16("123456789")!!
        val other = G7ScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -35, phoneSlotHeld = false, serialCrc16 = targetCrc xor 0x01)
        val mine = G7ScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -90, phoneSlotHeld = true, serialCrc16 = targetCrc)

        val ranked = DexcomG7StartRules.rank(listOf(other, mine), G7StoredSession(identity = identity))
        assertEquals(mine.address, ranked.first().address)
        assertTrue(DexcomG7StartRules.isBarcodeMatch(mine, identity))
        assertFalse(DexcomG7StartRules.isBarcodeMatch(other, identity))
        assertTrue(DexcomG7StartRules.isBarcodeMismatch(other, identity))
        assertFalse(DexcomG7StartRules.isBarcodeMismatch(mine, identity))
        assertFalse(DexcomG7StartRules.isBarcodeMismatch(other.copy(serialCrc16 = null), identity))
        assertFalse(DexcomG7StartRules.isBarcodeMismatch(other, G7SensorIdentity(pin = "8408")))

        assertEquals(
            mine,
            DexcomG7StartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = false,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomG7StartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = false,
                deviceChosenByUser = false,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomG7StartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = true,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomG7StartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = false,
                isPluginStopped = true,
            ),
        )
    }
}
