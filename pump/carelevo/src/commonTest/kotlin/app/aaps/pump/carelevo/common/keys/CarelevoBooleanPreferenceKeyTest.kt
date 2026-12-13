package app.aaps.pump.carelevo.common.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.carelevo.CarelevoStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CarelevoBooleanPreferenceKeyTest {

    @Test
    fun `has exactly the two declared keys`() {
        assertEquals(listOf(CarelevoBooleanPreferenceKey.CARELEVO_BUZZER_REMINDER,
            CarelevoBooleanPreferenceKey.CARELEVO_CAGE_DEFAULT_APPLIED), CarelevoBooleanPreferenceKey.entries.toList())
    }

    @Test
    fun `implements the BooleanPreferenceKey contract`() {
        CarelevoBooleanPreferenceKey.entries.forEach {
            assertIs<BooleanPreferenceKey>(it)
        }
    }

    @Test
    fun `buzzer reminder metadata`() {
        val k = CarelevoBooleanPreferenceKey.CARELEVO_BUZZER_REMINDER
        assertEquals("CARELEVO_BUZZER_REMINDER", k.key)
        assertFalse(k.defaultValue)
        assertEquals(CarelevoStrings.carelevo_patch_buzzer_alarm_title, k.title)
    }

    @Test
    fun `cage default applied metadata`() {
        val k = CarelevoBooleanPreferenceKey.CARELEVO_CAGE_DEFAULT_APPLIED
        assertEquals("carelevo_cage_default_applied", k.key)
        assertFalse(k.defaultValue)
        assertEquals(TextRef.Literal(""), k.title)
    }

    @Test
    fun `keys are unique and non-blank`() {
        val keys = CarelevoBooleanPreferenceKey.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(keys.toList().size, keys.toSet().size, "duplicates in keys")
        keys.forEach { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun `default flags match the enum defaults`() {
        CarelevoBooleanPreferenceKey.entries.forEach { k ->
            assertFalse(k.calculatedDefaultValue)
            assertFalse(k.engineeringModeOnly)
            assertFalse(k.defaultedBySM)
            assertTrue(k.showInApsMode)
            assertTrue(k.showInNsClientMode)
            assertTrue(k.showInPumpControlMode)
            assertNull(k.dependency)
            assertNull(k.negativeDependency)
            assertFalse(k.hideParentScreenIfHidden)
            assertTrue(k.exportable)
        }
    }
}
