package app.aaps.core.data.pump.defs

import app.aaps.core.data.model.IDs
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class PumpModelIdTest {

    /** A saved bolus calculation and the stored bolus infos have the name as plain text, as it was with the enum. */
    @Test
    fun `the JSON of a record has the plain name`() {
        val text = """{"pumpType":"EQUIL","pumpSerial":"7000F3","pumpId":5}"""
        val ids = IDs(pumpType = PumpModelId("EQUIL"), pumpSerial = "7000F3", pumpId = 5L)
        assertEquals(text, Json.encodeToString(IDs.serializer(), ids))
        assertEquals(ids, Json.decodeFromString(IDs.serializer(), text))
    }

    /** From a pump whose driver is not in this build. It once became "no pump", or the text could not be read at all. */
    @Test
    fun `a name that this build does not know stays`() {
        assertEquals("PUMP_OF_LATER", PumpModelId.of("PUMP_OF_LATER")?.name)
        assertEquals("PUMP_OF_LATER", Json.decodeFromString(IDs.serializer(), """{"pumpType":"PUMP_OF_LATER"}""").pumpType?.name)
    }

    @Test
    fun `a record without a name has no pump`() {
        assertNull(PumpModelId.of(null))
        assertNull(PumpModelId.of(""))
    }

    @Test
    fun `the user and the cache have the names of the old records`() {
        assertEquals("USER", PumpModelId.USER.name)
        assertEquals("CACHE", PumpModelId.CACHE.name)
        assertEquals("YPSOPUMP", "${PumpModelId("YPSOPUMP")}")
    }
}
