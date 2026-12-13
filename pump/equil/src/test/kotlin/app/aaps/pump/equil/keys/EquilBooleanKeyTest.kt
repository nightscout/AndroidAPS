package app.aaps.pump.equil.keys

import app.aaps.shared.tests.TestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EquilBooleanKeyTest : TestBase() {

    /** The alarm level flags are gone: `EquilAlerts` keeps when each level was reached. */
    @Test
    fun `only the basal flag is left`() {
        assertEquals(listOf(EquilBooleanKey.BasalSet), EquilBooleanKey.entries)
        assertEquals(EquilBooleanKey.BasalSet, EquilBooleanKey.valueOf("BasalSet"))
    }

    @Test
    fun `BasalSet should have correct properties`() {
        assertEquals("key_equil_basal_set", EquilBooleanKey.BasalSet.key)
        assertFalse(EquilBooleanKey.BasalSet.defaultValue)
        assertTrue(EquilBooleanKey.BasalSet.exportable)
    }
}
