package app.aaps.pump.carelevo.common.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.carelevo.CarelevoStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CarelevoIntPreferenceKeyTest {

    @Test
    fun `has exactly the two declared keys`() {
        assertEquals(listOf(CarelevoIntPreferenceKey.CARELEVO_PATCH_EXPIRATION_REMINDER_HOURS,
            CarelevoIntPreferenceKey.CARELEVO_LOW_INSULIN_REMINDER_UNITS), CarelevoIntPreferenceKey.entries.toList())
    }

    @Test
    fun `implements the IntPreferenceKey contract`() {
        CarelevoIntPreferenceKey.entries.forEach {
            assertIs<IntPreferenceKey>(it)
        }
    }

    @Test
    fun `patch expiration reminder metadata`() {
        val k = CarelevoIntPreferenceKey.CARELEVO_PATCH_EXPIRATION_REMINDER_HOURS
        assertEquals("CARELEVO_PATCH_EXPIRATION_REMINDER_HOURS", k.key)
        assertEquals(116, k.defaultValue)
        assertEquals(CarelevoStrings.carelevo_patch_expiration_reminders_title_value, k.title)
        assertEquals(PreferenceType.LIST, k.preferenceType)
    }

    @Test
    fun `low insulin reminder metadata`() {
        val k = CarelevoIntPreferenceKey.CARELEVO_LOW_INSULIN_REMINDER_UNITS
        assertEquals("CARELEVO_LOW_INSULIN_EXPIRATION_REMINDER_HOURS", k.key)
        assertEquals(30, k.defaultValue)
        assertEquals(CarelevoStrings.carelevo_low_reservoir_reminders_title_value, k.title)
        assertEquals(PreferenceType.LIST, k.preferenceType)
    }

    @Test
    fun `keys are unique and non-blank`() {
        val keys = CarelevoIntPreferenceKey.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(keys.toList().size, keys.toSet().size, "duplicates in keys")
        keys.forEach { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun `min and max fall back to the Int range defaults`() {
        CarelevoIntPreferenceKey.entries.forEach { k ->
            assertEquals(Int.MIN_VALUE, k.min)
            assertEquals(Int.MAX_VALUE, k.max)
        }
    }

    @Test
    fun `entries map defaults to empty`() {
        CarelevoIntPreferenceKey.entries.forEach { k ->
            assertTrue(k.entries.isEmpty())
        }
    }

    @Test
    fun `default flags match the enum defaults`() {
        CarelevoIntPreferenceKey.entries.forEach { k ->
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
