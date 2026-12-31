package app.aaps.pump.equil

import kotlin.test.Test
import kotlin.test.assertEquals

class EquilPumpModelTest {

    /** They stand in the saved treatments and in the settings of the clients. */
    @Test
    fun theStoredNamesNeverChange() {
        assertEquals("EQUIL", EquilPumpModel.id.name)
        assertEquals("Equil", EquilPumpModel.description)
        assertEquals("Equil", EquilPumpModel.source.name)
    }
}
