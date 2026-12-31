package app.aaps.database.persistence.converters

import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.PumpType
import kotlin.test.Test
import kotlin.test.assertEquals

/** The names in the database. `pump-limits.txt` in the app module records the name of every pump. */
internal class PumpModelIdExtensionTest {

    @Test
    fun `every pump comes back from the database as itself`() {
        PumpType.entries.forEach { assertEquals(it.id, pumpModelIdFromDb(it.id.toDb())) }
    }

    @Test
    fun `no two pumps have the same name in the database`() {
        val names = PumpType.entries.map { it.id.toDb() }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `six pumps have another name in the database`() {
        val renamed = mapOf(
            // The two names of the Insight are the other way round in the database.
            "ACCU_CHEK_INSIGHT_VIRTUAL" to "ACCU_CHEK_INSIGHT",
            "ACCU_CHEK_INSIGHT" to "ACCU_CHEK_INSIGHT_BLUETOOTH",
            "MEDTRONIC_512_712" to "MEDTRONIC_512_517",
            "EOFLOW_EOPATCH2" to "EOPATCH2",
            "MEDTRUM_NANO" to "MEDTRUM",
            "CAREMEDI_CARELEVO" to "CARELEVO"
        )
        renamed.forEach { (pump, name) ->
            assertEquals(name, PumpModelId(pump).toDb())
            assertEquals(PumpModelId(pump), pumpModelIdFromDb(name))
        }
        // All other pumps that the app defines are in `pump-limits.txt`.
        PumpType.entries.filter { it.name !in renamed }.forEach { assertEquals(it.name, it.id.toDb()) }
    }

    /** From a pump whose driver is not in this build. The treatment keeps the name, so it is not taken for another pump's. */
    @Test
    fun `a name that this build does not know stays as it is`() {
        assertEquals("PUMP_OF_LATER", PumpModelId("PUMP_OF_LATER").toDb())
        assertEquals(PumpModelId("PUMP_OF_LATER"), pumpModelIdFromDb("PUMP_OF_LATER"))
    }
}
