package app.aaps.pump.carelevo.presentation.type

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal class CarelevoScreenTypeTest {

    @Test
    fun `has exactly four screens in declaration order`() {
        assertEquals(listOf(CarelevoScreenType.CONNECTION_FLOW_START,
            CarelevoScreenType.PATCH_DISCARD,
            CarelevoScreenType.SAFETY_CHECK,
            CarelevoScreenType.NEEDLE_INSERTION), CarelevoScreenType.entries.toList())
    }

    @Test
    fun `ordinals are contiguous from zero`() {
        assertEquals(0, CarelevoScreenType.CONNECTION_FLOW_START.ordinal)
        assertEquals(1, CarelevoScreenType.PATCH_DISCARD.ordinal)
        assertEquals(2, CarelevoScreenType.SAFETY_CHECK.ordinal)
        assertEquals(3, CarelevoScreenType.NEEDLE_INSERTION.ordinal)
    }

    @Test
    fun `valueOf resolves each name`() {
        CarelevoScreenType.entries.forEach { type ->
            assertEquals(type, CarelevoScreenType.valueOf(type.name))
        }
    }

    @Test
    fun `valueOf rejects an unknown name`() {
        assertFailsWith<IllegalArgumentException> { CarelevoScreenType.valueOf("NOPE") }
    }
}
