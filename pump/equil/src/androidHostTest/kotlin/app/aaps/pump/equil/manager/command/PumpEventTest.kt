package app.aaps.pump.equil.manager.command

import app.aaps.pump.equil.EquilStrings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PumpEventTest {

    @Test
    fun `eventText should return the text of known events`() {
        assertEquals(EquilStrings.equil_history_item1, PumpEvent.eventText(4, 1, 1))
        assertEquals(EquilStrings.equil_history_item2, PumpEvent.eventText(4, 1, 2))
        assertEquals(EquilStrings.equil_history_item3, PumpEvent.eventText(4, 2, 2))
    }

    @Test
    fun `eventText should return null for unknown event`() {
        assertNull(PumpEvent.eventText(99, 99, 99))
    }

    @Test
    fun `eventText should handle all port 4 events`() {
        assertEquals(EquilStrings.equil_history_item4, PumpEvent.eventText(4, 3, 0))
        assertEquals(EquilStrings.equil_history_item5, PumpEvent.eventText(4, 3, 2))
        assertEquals(EquilStrings.equil_history_item6, PumpEvent.eventText(4, 5, 0))
        assertEquals(EquilStrings.equil_history_item7, PumpEvent.eventText(4, 5, 1))
        assertEquals(EquilStrings.equil_history_item8, PumpEvent.eventText(4, 6, 1))
        assertEquals(EquilStrings.equil_history_item9, PumpEvent.eventText(4, 6, 2))
        assertEquals(EquilStrings.equil_history_item10, PumpEvent.eventText(4, 7, 0))
        assertEquals(EquilStrings.equil_history_item11, PumpEvent.eventText(4, 8, 0))
        assertEquals(EquilStrings.equil_history_item12, PumpEvent.eventText(4, 9, 0))
        assertEquals(EquilStrings.equil_history_item13, PumpEvent.eventText(4, 10, 0))
        assertEquals(EquilStrings.equil_history_item14, PumpEvent.eventText(4, 11, 0))
    }

    @Test
    fun `eventText should handle all port 5 events`() {
        assertEquals(EquilStrings.equil_history_item15, PumpEvent.eventText(5, 0, 1))
        assertEquals(EquilStrings.equil_history_item16, PumpEvent.eventText(5, 0, 2))
        assertEquals(EquilStrings.equil_history_item17, PumpEvent.eventText(5, 1, 0))
        assertEquals(EquilStrings.equil_history_item18, PumpEvent.eventText(5, 1, 2))
    }

    @Test
    fun `eventText should return null for placeholder event`() {
        assertNull(PumpEvent.eventText(4, 0, 0))
    }
}
