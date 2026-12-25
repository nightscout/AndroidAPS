package app.aaps.plugins.dexcomg7.driver.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7AdvCandidateTest {

    @Test
    fun isG7FamilyName_matchesJugglucoPrefixes() {
        assertTrue(G7AdvCandidate.isG7FamilyName("DX02aS"))
        // DX01 is the Dexcom Stelo, refused on purpose.
        assertFalse(G7AdvCandidate.isG7FamilyName("DX01xx"))
        assertTrue(G7AdvCandidate.isG7FamilyName("DXCMab"))
        assertFalse(G7AdvCandidate.isG7FamilyName("DexcomONE"))
        assertFalse(G7AdvCandidate.isG7FamilyName("Dexcom65"))
    }

    @Test
    fun nameMatchesSoft_rejectsG6MarketingNames() {
        assertTrue(G7AdvCandidate.nameMatchesSoft("DX02aS"))
        assertFalse(G7AdvCandidate.nameMatchesSoft("Dexcom65"))
        assertFalse(G7AdvCandidate.nameMatchesSoft("DexcomONE"))
    }

    @Test
    fun isCandidate_rejectsDexcom65UnlessStickyMac() {
        assertFalse(G7AdvCandidate.isCandidate("Dexcom65", "F2:08:F3:22:6B:77", session = null))
        val sticky = G7StoredSession(
            identity = G7SensorIdentity(pin = "1234"),
            lastMac = "F2:08:F3:22:6B:77",
            lastDeviceName = "Dexcom65",
        )
        // Sticky MAC still matches (reconnect to stored device) — UI should not offer it for ONE+.
        assertTrue(G7AdvCandidate.isCandidate("Dexcom65", "F2:08:F3:22:6B:77", sticky))
    }

    @Test
    fun stickyMacAndNamePreferred() {
        val session = G7StoredSession(
            identity = G7SensorIdentity(pin = "1234", serial = "SER1"),
            lastMac = "AA:BB:CC:DD:EE:FF",
            lastDeviceName = "DX02aS",
        )
        assertTrue(G7AdvCandidate.isCandidate("DX02aS", "11:22:33:44:55:66", session))
        assertTrue(G7AdvCandidate.isCandidate("Other", "AA:BB:CC:DD:EE:FF", session))
        assertTrue(G7AdvCandidate.rankScore("DX02aS", "AA:BB:CC:DD:EE:FF", -70, session) > G7AdvCandidate.rankScore("DX02zz", "11:22:33:44:55:66", -40, session))
    }

    // ------------ scanHintFor(): rank this scan from the code on screen ------------

    @Test
    fun scanHintFor_sameCode_keepsTheStoredSensorSticky() {
        val stored = storedSensor(pin = "1234")
        assertEquals(stored, G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "1234")))
    }

    @Test
    fun scanHintFor_newCode_dropsStoredMacAndName() {
        val hint = G7AdvCandidate.scanHintFor(storedSensor(pin = "1234"), G7SensorIdentity(pin = "5678"))!!

        assertEquals("5678", hint.identity.pin)
        assertNull(hint.lastMac)
        assertNull(hint.lastDeviceName)
    }

    @Test
    fun scanHintFor_serialDecidesWhenBothSidesKnowIt() {
        // The code is not unique, so the same four digits on another serial is another sensor…
        val stored = storedSensor(pin = "1234", serial = "SER1")
        val other = G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "1234", serial = "SER2"))!!
        assertNull(other.lastMac)

        // …and the same serial is the same sensor, whatever the code says.
        assertEquals(stored, G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "9999", serial = "SER1")))
    }

    @Test
    fun scanHintFor_firstPairingHasNothingSticky() {
        assertNull(G7AdvCandidate.scanHintFor(null, null))

        val fresh = G7AdvCandidate.scanHintFor(null, G7SensorIdentity(pin = "1234"))!!
        assertNull(fresh.lastMac)
        assertNull(fresh.lastDeviceName)
    }

    @Test
    fun scanHintFor_noCodeOnScreen_leavesTheStoreAlone() {
        // Nothing on screen contradicts the store, so a plain reconnect still ranks as before.
        val stored = storedSensor(pin = "1234")
        assertEquals(stored, G7AdvCandidate.scanHintFor(stored, onScreen = null))
    }

    @Test
    fun newCode_theOldTransmitterLosesItsBoost() {
        val stored = storedSensor(pin = "1234")
        val hint = G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "5678"))

        // The sensor being replaced is far away, the new one is right here. With the code on screen
        // the near sensor now ranks first…
        assertTrue(G7AdvCandidate.rankScore("DX02aS", STORED_MAC, -90, hint) < G7AdvCandidate.rankScore("DX02zz", OTHER_MAC, -50, hint))
        // …while ranking with the store, which is what the screen used to do, put it last.
        assertTrue(G7AdvCandidate.rankScore("DX02aS", STORED_MAC, -90, stored) > G7AdvCandidate.rankScore("DX02zz", OTHER_MAC, -50, stored))
    }

    private fun storedSensor(pin: String, serial: String? = null) = G7StoredSession(
        identity = G7SensorIdentity(pin = pin, serial = serial),
        lastMac = STORED_MAC,
        lastDeviceName = "DX02aS",
    )

    private companion object {

        const val STORED_MAC = "AA:BB:CC:DD:EE:FF"
        const val OTHER_MAC = "11:22:33:44:55:66"
    }

    @Test
    fun `a Stelo is refused even with a stored name or address`() {
        assertTrue(G7AdvCandidate.isUnsupportedStelo("DX01ab"))
        assertTrue(G7AdvCandidate.isUnsupportedStelo(" dx01ab"))
        assertFalse(G7AdvCandidate.isUnsupportedStelo("DX02ab"))
        assertFalse(G7AdvCandidate.isUnsupportedStelo("DXCMab"))
        assertFalse(G7AdvCandidate.isUnsupportedStelo(null))
        val stored = G7StoredSession(G7SensorIdentity(pin = "1234"), lastMac = "AA:BB:CC:DD:EE:FF", lastDeviceName = "DX01ab")
        assertFalse(G7AdvCandidate.isCandidate("DX01ab", "AA:BB:CC:DD:EE:FF", stored))
        assertFalse(G7AdvCandidate.isCandidate("DX01ab", null, null))
    }

    @Test
    fun `serial CRC match outranks closer free sensors even when its phone slot is held`() {
        val serial = "123456789"
        val expectedCrc = G7AdvSlot.expectedSerialCrc16(serial)!!
        val hint = G7StoredSession(identity = G7SensorIdentity(pin = "8408", serial = serial))

        val matchedHeld = G7AdvCandidate.rankScore(
            name = "DX02AA",
            address = "11:11:11:11:11:11",
            rssi = -95,
            session = hint,
            phoneSlotHeld = true,
            serialCrc16 = expectedCrc,
        )
        val otherFree = G7AdvCandidate.rankScore(
            name = "DX02BB",
            address = "22:22:22:22:22:22",
            rssi = -35,
            session = hint,
            phoneSlotHeld = false,
            serialCrc16 = expectedCrc xor 0x00FF,
        )
        assertTrue(matchedHeld > otherFree)
    }
}
