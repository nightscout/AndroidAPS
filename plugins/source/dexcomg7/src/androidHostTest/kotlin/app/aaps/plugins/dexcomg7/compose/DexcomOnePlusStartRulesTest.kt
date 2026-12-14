package app.aaps.plugins.dexcomg7.compose

import app.aaps.plugins.dexcomoneplus.identity.OnePlusAdvSlot
import app.aaps.plugins.dexcomoneplus.identity.OnePlusSensorIdentity
import app.aaps.plugins.dexcomoneplus.identity.OnePlusStoredSession
import app.aaps.plugins.dexcomoneplus.scan.OnePlusScanResult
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
class DexcomOnePlusStartRulesTest {

    private fun hit(address: String, name: String? = null, rssi: Int = -70) =
        OnePlusScanResult(address = address, name = name, rssi = rssi)

    private fun stored(mac: String?, pin: String = "1234", serial: String? = "ABCD") =
        OnePlusStoredSession(
            identity = OnePlusSensorIdentity(pin = pin, serial = serial),
            lastMac = mac,
        )

    // ------------ codeEntry(): what the code field shows ------------

    /** A whole applicator code: 01 + GTIN, 21 + serial, 240 + the 4-digit code. */
    private val applicatorCode = "\u001d010123456789012321ABCD12345678\u001d2401234"

    @Test
    fun `a scanned applicator code shows only its four digits and keeps the serial`() {
        val entry = DexcomOnePlusStartRules.codeEntry(applicatorCode, scanned = null)
        assertEquals("1234", entry.shown)
        assertEquals("1234", entry.identity?.pin)
        assertEquals("ABCD12345678", entry.identity?.serial)
    }

    @Test
    fun `the same four digits keep the scanned serial`() {
        val scanned = DexcomOnePlusStartRules.codeEntry(applicatorCode, scanned = null).identity
        val entry = DexcomOnePlusStartRules.codeEntry("1234", scanned)
        assertEquals("1234", entry.shown)
        assertEquals("ABCD12345678", entry.identity?.serial)
    }

    @Test
    fun `other digits are another sensor and carry no serial`() {
        val scanned = DexcomOnePlusStartRules.codeEntry(applicatorCode, scanned = null).identity
        val entry = DexcomOnePlusStartRules.codeEntry("5678", scanned)
        assertEquals("5678", entry.shown)
        assertEquals("5678", entry.identity?.pin)
        assertEquals(null, entry.identity?.serial)
    }

    @Test
    fun `a code that is not complete yet is shown as typed and gives no identity`() {
        val entry = DexcomOnePlusStartRules.codeEntry("12", scanned = null)
        assertEquals("12", entry.shown)
        assertEquals(null, entry.identity)
    }

    // ------------ signalBars(): what the row draws ------------

    @Test
    fun `a stored sensor with no live sighting draws no bars`() {
        assertEquals(0, DexcomOnePlusStartRules.signalBars(0))
    }

    @Test
    fun `a strong signal draws four bars and a weak one draws one`() {
        assertEquals(4, DexcomOnePlusStartRules.signalBars(-55))
        assertEquals(4, DexcomOnePlusStartRules.signalBars(-60))
        assertEquals(3, DexcomOnePlusStartRules.signalBars(-61))
        assertEquals(3, DexcomOnePlusStartRules.signalBars(-70))
        assertEquals(2, DexcomOnePlusStartRules.signalBars(-71))
        assertEquals(2, DexcomOnePlusStartRules.signalBars(-80))
        assertEquals(1, DexcomOnePlusStartRules.signalBars(-81))
        assertEquals(1, DexcomOnePlusStartRules.signalBars(-110))
    }

    // ------------ rank(): the order the list is drawn in ------------

    @Test
    fun `the stored sensor is offered before a stronger neighbour`() {
        val neighbour = hit("AA:AA:AA:AA:AA:AA", name = "DXCM00", rssi = -40)
        val mine = hit("BB:BB:BB:BB:BB:BB", name = "DXCM11", rssi = -85)
        val ranked = DexcomOnePlusStartRules.rank(
            listOf(neighbour, mine),
            stored(mac = "BB:BB:BB:BB:BB:BB"),
        )
        assertEquals(mine.address, ranked.first().address)
    }

    @Test
    fun `without a hint the stronger signal comes first`() {
        val far = hit("AA:AA:AA:AA:AA:AA", name = "DXCM00", rssi = -85)
        val near = hit("BB:BB:BB:BB:BB:BB", name = "DXCM11", rssi = -45)
        val ranked = DexcomOnePlusStartRules.rank(listOf(far, near), hint = null)
        assertEquals(near.address, ranked.first().address)
    }

    @Test
    fun `ranking keeps every sensor it was given`() {
        val devices = listOf(hit("AA:AA:AA:AA:AA:AA"), hit("BB:BB:BB:BB:BB:BB"), hit("CC:CC:CC:CC:CC:CC"))
        val ranked = DexcomOnePlusStartRules.rank(devices, stored(mac = "CC:CC:CC:CC:CC:CC"))
        assertEquals(devices.map { it.address }.toSet(), ranked.map { it.address }.toSet())
    }

    @Test
    fun `a free sensor is offered before one another phone holds`() {
        val heldNear = OnePlusScanResult(address = "AA:AA:AA:AA:AA:AA", name = "DX02aa", rssi = -40, phoneSlotHeld = true)
        val freeFar = OnePlusScanResult(address = "BB:BB:BB:BB:BB:BB", name = "DX02bb", rssi = -90, phoneSlotHeld = false)
        val ranked = DexcomOnePlusStartRules.rank(listOf(heldNear, freeFar), hint = null)
        assertEquals(freeFar.address, ranked.first().address)
    }

    @Test
    fun `the stored sensor stays first even when its slot is held`() {
        val mine = OnePlusScanResult(address = "AA:AA:AA:AA:AA:AA", name = null, rssi = -90, phoneSlotHeld = true)
        val other = OnePlusScanResult(address = "BB:BB:BB:BB:BB:BB", name = null, rssi = -40, phoneSlotHeld = false)
        val ranked = DexcomOnePlusStartRules.rank(listOf(other, mine), stored(mac = "AA:AA:AA:AA:AA:AA"))
        assertEquals(mine.address, ranked.first().address)
    }

    @Test
    fun `the held label is shown for another sensor and not for the stored one`() {
        val held = OnePlusScanResult(address = "AA:AA:AA:AA:AA:AA", name = null, rssi = -60, phoneSlotHeld = true)
        assertTrue(DexcomOnePlusStartRules.showsSlotHeld(held, storedMac = null))
        assertTrue(DexcomOnePlusStartRules.showsSlotHeld(held, storedMac = "BB:BB:BB:BB:BB:BB"))
        assertFalse(DexcomOnePlusStartRules.showsSlotHeld(held, storedMac = "aa:aa:aa:aa:aa:aa"))
        assertFalse(DexcomOnePlusStartRules.showsSlotHeld(held.copy(phoneSlotHeld = null), storedMac = null))
    }

    // ------------ adoptsAnotherSensor(): when the screen asks before overwriting ------------

    @Test
    fun `an empty slot adopts without a question`() {
        assertFalse(DexcomOnePlusStartRules.adoptsAnotherSensor(storedMac = null, address = "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `the same sensor in different letter case is not another sensor`() {
        assertFalse(
            DexcomOnePlusStartRules.adoptsAnotherSensor(
                storedMac = "aa:bb:cc:dd:ee:ff",
                address = "AA:BB:CC:DD:EE:FF",
            ),
        )
    }

    @Test
    fun `a different MAC in the slot is another sensor`() {
        assertTrue(
            DexcomOnePlusStartRules.adoptsAnotherSensor(
                storedMac = "AA:BB:CC:DD:EE:FF",
                address = "11:22:33:44:55:66",
            ),
        )
    }

    // ------------ barcode CRC matching & autoConnectTarget() ------------

    @Test
    fun `barcode CRC match ranks first and triggers autoConnectTarget only when armed`() {
        val identity = OnePlusSensorIdentity(pin = "8408", serial = "123456789")
        val targetCrc = OnePlusAdvSlot.expectedSerialCrc16("123456789")!!
        val other = OnePlusScanResult("AA:AA:AA:AA:AA:AA", "DX02AA", rssi = -35, phoneSlotHeld = false, serialCrc16 = targetCrc xor 0x01)
        val mine = OnePlusScanResult("BB:BB:BB:BB:BB:BB", "DX02BB", rssi = -90, phoneSlotHeld = true, serialCrc16 = targetCrc)

        val ranked = DexcomOnePlusStartRules.rank(listOf(other, mine), OnePlusStoredSession(identity = identity))
        assertEquals(mine.address, ranked.first().address)
        assertTrue(DexcomOnePlusStartRules.isBarcodeMatch(mine, identity))
        assertFalse(DexcomOnePlusStartRules.isBarcodeMatch(other, identity))
        assertTrue(DexcomOnePlusStartRules.isBarcodeMismatch(other, identity))
        assertFalse(DexcomOnePlusStartRules.isBarcodeMismatch(mine, identity))
        assertFalse(DexcomOnePlusStartRules.isBarcodeMismatch(other.copy(serialCrc16 = null), identity))
        assertFalse(DexcomOnePlusStartRules.isBarcodeMismatch(other, OnePlusSensorIdentity(pin = "8408")))

        assertEquals(
            mine,
            DexcomOnePlusStartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = false,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomOnePlusStartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = false,
                deviceChosenByUser = false,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomOnePlusStartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = true,
                isPluginStopped = false,
            ),
        )
        assertNull(
            DexcomOnePlusStartRules.autoConnectTarget(
                devices = listOf(other, mine),
                identity = identity,
                armed = true,
                deviceChosenByUser = false,
                isPluginStopped = true,
            ),
        )
    }
}
