package app.aaps.pump.equil

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The table Microtech gave in December 2026, see [EquilSupport]. */
class EquilSupportTest {

    @Test
    fun `serials A D 0 1 3 need firmware 5_3 and use 500`() {
        for (serial in listOf("A12345", "D12345", "012345", "112345", "312345")) {
            assertEquals(500, EquilSupport.resistanceThreshold(serial, "5.3"))
            assertEquals(500, EquilSupport.resistanceThreshold(serial, "5.5"))
            assertEquals(500, EquilSupport.resistanceThreshold(serial, "6.0"))
            assertNull(EquilSupport.resistanceThreshold(serial, "5.2"))
            assertNull(EquilSupport.resistanceThreshold(serial, "4.9"))
        }
    }

    @Test
    fun `an A pump with firmware 2 uses 220`() {
        assertEquals(220, EquilSupport.resistanceThreshold("A12345", "2.0"))
        assertEquals(220, EquilSupport.resistanceThreshold("A12345", "2.1"))
        assertEquals(220, EquilSupport.resistanceThreshold("A12345", "2.9"))
        // Up to 3.0, and from 3.0 to 5.2 no A pump is supported
        assertNull(EquilSupport.resistanceThreshold("A12345", "3.0"))
        assertNull(EquilSupport.resistanceThreshold("A12345", "1.9"))
    }

    @Test
    fun `firmware 2 is the special version of A pumps only`() {
        for (serial in listOf("D12345", "012345", "112345", "312345")) {
            assertNull(EquilSupport.resistanceThreshold(serial, "2.1"))
        }
    }

    @Test
    fun `serials 6 7 8 9 need firmware 1_0 and use 220`() {
        for (serial in listOf("612345", "712345", "812345", "912345")) {
            assertEquals(220, EquilSupport.resistanceThreshold(serial, "1.0"))
            assertEquals(220, EquilSupport.resistanceThreshold(serial, "2.2"))
            assertEquals(220, EquilSupport.resistanceThreshold(serial, "5.3"))
            assertNull(EquilSupport.resistanceThreshold(serial, "0.9"))
        }
    }

    @Test
    fun `a serial Microtech does not list is not supported`() {
        for (serial in listOf("212345", "412345", "512345", "B12345", "C12345", "E12345", "F12345")) {
            for (firmware in listOf("1.0", "2.1", "5.3", "9.9")) {
                assertNull(EquilSupport.resistanceThreshold(serial, firmware))
            }
        }
    }

    @Test
    fun `the firmware is compared as whole numbers`() {
        // As a decimal number 5.10 would be 5.1, lower than 5.3
        assertEquals(500, EquilSupport.resistanceThreshold("A12345", "5.10"))
        assertEquals(220, EquilSupport.resistanceThreshold("A12345", "2.10"))
    }

    @Test
    fun `the serial may have the Bluetooth name in front and be lower case`() {
        assertEquals(220, EquilSupport.resistanceThreshold("Equil - A12345", "2.1"))
        assertEquals(220, EquilSupport.resistanceThreshold("Equil - 712345", "1.0"))
        assertEquals(500, EquilSupport.resistanceThreshold("d12345", "5.3"))
    }

    @Test
    fun `without a serial or a firmware the pump is not supported`() {
        assertNull(EquilSupport.resistanceThreshold(null, "5.3"))
        assertNull(EquilSupport.resistanceThreshold("", "5.3"))
        assertNull(EquilSupport.resistanceThreshold("A12345", null))
        assertNull(EquilSupport.resistanceThreshold("A12345", ""))
        assertNull(EquilSupport.resistanceThreshold("A12345", "x.y"))
        // A byte above 127 reads as negative
        assertNull(EquilSupport.resistanceThreshold("A12345", "-5.3"))
        assertFalse(EquilSupport.isSupported("A12345", null))
        assertTrue(EquilSupport.isSupported("A12345", "5.3"))
    }
}
