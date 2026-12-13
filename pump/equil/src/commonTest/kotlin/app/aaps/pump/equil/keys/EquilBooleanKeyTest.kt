package app.aaps.pump.equil.keys

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EquilBooleanKeyTest {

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
