package app.aaps.plugins.dexcomg7.driver.identity

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7AdvCandidateTest {

    @Test
    fun isG7FamilyName_matchesJugglucoPrefixes() {
        assertThat(G7AdvCandidate.isG7FamilyName("DX02aS")).isTrue()
        // DX01 is the Dexcom Stelo, refused on purpose.
        assertThat(G7AdvCandidate.isG7FamilyName("DX01xx")).isFalse()
        assertThat(G7AdvCandidate.isG7FamilyName("DXCMab")).isTrue()
        assertThat(G7AdvCandidate.isG7FamilyName("DexcomONE")).isFalse()
        assertThat(G7AdvCandidate.isG7FamilyName("Dexcom65")).isFalse()
    }

    @Test
    fun nameMatchesSoft_rejectsG6MarketingNames() {
        assertThat(G7AdvCandidate.nameMatchesSoft("DX02aS")).isTrue()
        assertThat(G7AdvCandidate.nameMatchesSoft("Dexcom65")).isFalse()
        assertThat(G7AdvCandidate.nameMatchesSoft("DexcomONE")).isFalse()
    }

    @Test
    fun isCandidate_rejectsDexcom65UnlessStickyMac() {
        assertThat(
            G7AdvCandidate.isCandidate("Dexcom65", "F2:08:F3:22:6B:77", session = null),
        ).isFalse()
        val sticky = G7StoredSession(
            identity = G7SensorIdentity(pin = "1234"),
            lastMac = "F2:08:F3:22:6B:77",
            lastDeviceName = "Dexcom65",
        )
        // Sticky MAC still matches (reconnect to stored device) — UI should not offer it for ONE+.
        assertThat(
            G7AdvCandidate.isCandidate("Dexcom65", "F2:08:F3:22:6B:77", sticky),
        ).isTrue()
    }

    @Test
    fun stickyMacAndNamePreferred() {
        val session = G7StoredSession(
            identity = G7SensorIdentity(pin = "1234", serial = "SER1"),
            lastMac = "AA:BB:CC:DD:EE:FF",
            lastDeviceName = "DX02aS",
        )
        assertThat(
            G7AdvCandidate.isCandidate("DX02aS", "11:22:33:44:55:66", session),
        ).isTrue()
        assertThat(
            G7AdvCandidate.isCandidate("Other", "AA:BB:CC:DD:EE:FF", session),
        ).isTrue()
        assertThat(
            G7AdvCandidate.rankScore("DX02aS", "AA:BB:CC:DD:EE:FF", -70, session),
        ).isGreaterThan(
            G7AdvCandidate.rankScore("DX02zz", "11:22:33:44:55:66", -40, session),
        )
    }

    // ------------ scanHintFor(): rank this scan from the code on screen ------------

    @Test
    fun scanHintFor_sameCode_keepsTheStoredSensorSticky() {
        val stored = storedSensor(pin = "1234")
        assertThat(G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "1234")))
            .isEqualTo(stored)
    }

    @Test
    fun scanHintFor_newCode_dropsStoredMacAndName() {
        val hint = G7AdvCandidate.scanHintFor(storedSensor(pin = "1234"), G7SensorIdentity(pin = "5678"))!!

        assertThat(hint.identity.pin).isEqualTo("5678")
        assertThat(hint.lastMac).isNull()
        assertThat(hint.lastDeviceName).isNull()
    }

    @Test
    fun scanHintFor_serialDecidesWhenBothSidesKnowIt() {
        // The code is not unique, so the same four digits on another serial is another sensor…
        val stored = storedSensor(pin = "1234", serial = "SER1")
        val other = G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "1234", serial = "SER2"))!!
        assertThat(other.lastMac).isNull()

        // …and the same serial is the same sensor, whatever the code says.
        assertThat(G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "9999", serial = "SER1")))
            .isEqualTo(stored)
    }

    @Test
    fun scanHintFor_firstPairingHasNothingSticky() {
        assertThat(G7AdvCandidate.scanHintFor(null, null)).isNull()

        val fresh = G7AdvCandidate.scanHintFor(null, G7SensorIdentity(pin = "1234"))!!
        assertThat(fresh.lastMac).isNull()
        assertThat(fresh.lastDeviceName).isNull()
    }

    @Test
    fun scanHintFor_noCodeOnScreen_leavesTheStoreAlone() {
        // Nothing on screen contradicts the store, so a plain reconnect still ranks as before.
        val stored = storedSensor(pin = "1234")
        assertThat(G7AdvCandidate.scanHintFor(stored, onScreen = null)).isEqualTo(stored)
    }

    @Test
    fun newCode_theOldTransmitterLosesItsBoost() {
        val stored = storedSensor(pin = "1234")
        val hint = G7AdvCandidate.scanHintFor(stored, G7SensorIdentity(pin = "5678"))

        // The sensor being replaced is far away, the new one is right here. With the code on screen
        // the near sensor now ranks first…
        assertThat(
            G7AdvCandidate.rankScore("DX02aS", STORED_MAC, -90, hint),
        ).isLessThan(
            G7AdvCandidate.rankScore("DX02zz", OTHER_MAC, -50, hint),
        )
        // …while ranking with the store, which is what the screen used to do, put it last.
        assertThat(
            G7AdvCandidate.rankScore("DX02aS", STORED_MAC, -90, stored),
        ).isGreaterThan(
            G7AdvCandidate.rankScore("DX02zz", OTHER_MAC, -50, stored),
        )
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
        assertThat(G7AdvCandidate.isUnsupportedStelo("DX01ab")).isTrue()
        assertThat(G7AdvCandidate.isUnsupportedStelo(" dx01ab")).isTrue()
        assertThat(G7AdvCandidate.isUnsupportedStelo("DX02ab")).isFalse()
        assertThat(G7AdvCandidate.isUnsupportedStelo("DXCMab")).isFalse()
        assertThat(G7AdvCandidate.isUnsupportedStelo(null)).isFalse()
        val stored = G7StoredSession(G7SensorIdentity(pin = "1234"), lastMac = "AA:BB:CC:DD:EE:FF", lastDeviceName = "DX01ab")
        assertThat(G7AdvCandidate.isCandidate("DX01ab", "AA:BB:CC:DD:EE:FF", stored)).isFalse()
        assertThat(G7AdvCandidate.isCandidate("DX01ab", null, null)).isFalse()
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
        assertThat(matchedHeld).isGreaterThan(otherFree)
    }
}
