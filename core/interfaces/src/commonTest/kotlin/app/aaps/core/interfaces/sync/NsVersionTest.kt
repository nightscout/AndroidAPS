package app.aaps.core.interfaces.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NsVersionTest {

    @Test
    fun aReleaseVersionIsANumber() {
        assertEquals(150009, NsVersion.parse("15.0.9"))
        assertEquals(150000, NsVersion.parse("15.0.0"))
        assertEquals(141203, NsVersion.parse("14.12.3"))
    }

    @Test
    fun aMissingPartIsZero() {
        assertEquals(150000, NsVersion.parse("15"))
        assertEquals(150100, NsVersion.parse("15.1"))
    }

    /** Development builds report a suffix. Only the leading numbers count. */
    @Test
    fun aSuffixIsIgnored() {
        assertEquals(160000, NsVersion.parse("16.0.0-dev"))
        assertEquals(150009, NsVersion.parse(" 15.0.9 "))
        assertEquals(150009, NsVersion.parse("15.0.9.4"))
    }

    @Test
    fun aVersionThatCannotBeReadIsNull() {
        assertNull(NsVersion.parse(null))
        assertNull(NsVersion.parse(""))
        assertNull(NsVersion.parse("dev"))
        assertNull(NsVersion.parse("15..9"))
        // A part above 99 would run into the next part of the number
        assertNull(NsVersion.parse("15.100.0"))
    }

    @Test
    fun aNumberGivesItsVersionText() {
        assertEquals("15.0.9", NsVersion.text(150009))
        assertEquals("14.12.3", NsVersion.text(141203))
        assertEquals("15.0.9", NsVersion.text(NsVersion.parse("15.0.9")!!))
    }
}
