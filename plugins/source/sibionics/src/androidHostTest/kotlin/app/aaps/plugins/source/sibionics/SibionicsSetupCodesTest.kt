package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsSetupCodesTest {

    // Both codes are the examples in the Juggluco source (PhotoScan.java).
    private val gs1SensorCode = "0106972831640165112312091724120810LT41231108C\u001D21231108GEPD802JPP76"
    private val transmitterCode = "\u001D0106972831641483112411201726051910LT46241155C\u001D21P22411J6EP"

    @Test
    fun transmitterNameIsTheLastTenCharactersOfTheCode() {
        assertEquals(59, transmitterCode.length)
        assertEquals("P22411J6EP", SibionicsSetupCodes.transmitterName(transmitterCode))
    }

    @Test
    fun transmitterCodeWithACaretSeparatorIsReadTheSame() {
        assertEquals("P22411J6EP", SibionicsSetupCodes.transmitterName(transmitterCode.replace("\u001D", "^]")))
    }

    @Test
    fun transmitterNameTypedByHandIsTaken() {
        assertEquals("P22411J6EP", SibionicsSetupCodes.transmitterName(" p22411j6ep "))
    }

    @Test
    fun aSensorCodeIsNotATransmitterCode() {
        assertNull(SibionicsSetupCodes.transmitterName(gs1SensorCode))
    }

    @Test
    fun otherTextIsNotATransmitterCode() {
        assertNull(SibionicsSetupCodes.transmitterName(""))
        assertNull(SibionicsSetupCodes.transmitterName(null))
        assertNull(SibionicsSetupCodes.transmitterName("HELLO-QR-123"))
        assertNull(SibionicsSetupCodes.transmitterName("https://example.org/0697283164/P22411J6EPX"))
    }

    @Test
    fun aDeviceIsTheTransmitterOnlyWithTheSameName() {
        assertTrue(SibionicsSetupCodes.isTransmitter("P22411J6EP", "P22411J6EP"))
        assertTrue(SibionicsSetupCodes.isTransmitter("p22411j6ep", "P22411J6EP"))
        assertFalse(SibionicsSetupCodes.isTransmitter("P22411J6EQ", "P22411J6EP"))
        assertFalse(SibionicsSetupCodes.isTransmitter(null, "P22411J6EP"))
        assertFalse(SibionicsSetupCodes.isTransmitter("", ""))
    }

    @Test
    fun aCodeIsShownWithItsGroupSeparatorsWrittenOut() {
        assertEquals("<GS>0106972831641483112411201726051910LT46241155C<GS>21P22411J6EP", SibionicsSetupCodes.readable(transmitterCode))
        assertEquals("", SibionicsSetupCodes.readable(null))
    }

    @Test
    fun onlyTheWholeTransmitterCodeIsToldApartFromASensorCode() {
        assertTrue(SibionicsSetupCodes.isTransmitterCode(transmitterCode))
        assertTrue(SibionicsSetupCodes.isTransmitterCode(transmitterCode.replace("", "")))
        assertFalse(SibionicsSetupCodes.isTransmitterCode(gs1SensorCode))
        assertFalse(SibionicsSetupCodes.isTransmitterCode("P22411J6EP"))
        assertFalse(SibionicsSetupCodes.isTransmitterCode(null))
    }
}
