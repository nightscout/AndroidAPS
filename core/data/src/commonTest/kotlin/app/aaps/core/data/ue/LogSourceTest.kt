package app.aaps.core.data.ue

import kotlin.test.Test
import kotlin.test.assertEquals

class LogSourceTest {

    @Test
    fun aPartOfTheAppIsFoundByItsStoredName() {
        for (source in Sources.entries) assertEquals(source, LogSource.fromName(source.name))
    }

    @Test
    fun anyOtherStoredNameBelongsToADriverAndKeepsItsText() {
        val source = LogSource.fromName("Carelevo")

        assertEquals(DriverLogSource("Carelevo"), source)
        assertEquals("Carelevo", source.name)
    }
}
