package app.aaps.database.persistence.converters

import app.aaps.core.data.model.UE
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.data.ue.Sources
import kotlin.test.Test
import kotlin.test.assertEquals

class UserEntryExtensionTest {

    private fun entry(source: LogSource) = UE(id = 1, timestamp = 1_000, utcOffset = 0, action = Action.BOLUS, source = source, note = "note", values = emptyList())

    @Test
    fun anEntryOfTheAppComesBackFromTheDatabaseUnchanged() {
        for (source in Sources.entries) assertEquals(entry(source), entry(source).toDb().fromDb())
    }

    @Test
    fun anEntryOfADriverComesBackFromTheDatabaseUnchanged() {
        val entry = entry(DriverLogSource("Carelevo"))

        assertEquals("Carelevo", entry.toDb().source)
        assertEquals(entry, entry.toDb().fromDb())
    }
}
