package app.aaps.plugins.source.libre2.logs

import app.aaps.plugins.source.libre2.Libre2LogMarkers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the sensor log screen shows, and what it must not lose. */
class Libre2LogReaderTest {

    @Test
    fun `keeps only the lines of the Libre 2 driver`() {
        val lines = listOf(
            "10:00:00.001 [main] I/BGSOURCE: something from another source",
            "10:00:00.002 [main] I/LIBRE2: LIBRE2_SESSION: [***BCD] streaming",
            "10:00:00.003 [main] D/LoopPlugin: something else",
            "10:00:00.004 [main] I/LIBRE2_OTHER: a name that only starts the same",
        )

        assertEquals(listOf("10:00:00.002 [main] I/LIBRE2: LIBRE2_SESSION: [***BCD] streaming"), Libre2LogReader.keep(lines, 100))
    }

    @Test
    fun `a stack trace stays with the line it belongs to`() {
        val lines = listOf(
            "10:00:00.001 [main] E/LIBRE2: LIBRE2_ERROR: [***BCD] saving values failed",
            "java.io.IOException: disk full",
            "\tat app.aaps.plugins.source.libre2.Libre2Manager.storeReadings(Libre2Manager.kt:120)",
            "10:00:00.002 [main] E/OtherPlugin: not ours",
            "java.lang.IllegalStateException: not ours either",
        )

        val kept = Libre2LogReader.keep(lines, 100)

        assertEquals(3, kept.size)
        assertEquals("java.io.IOException: disk full", kept[1])
        assertFalse("java.lang.IllegalStateException: not ours either" in kept, "$kept")
    }

    @Test
    fun `when there are too many lines the newest are kept`() {
        val lines = (1..10).map { "10:00:00.00$it [main] I/LIBRE2: line $it" }

        val kept = Libre2LogReader.keep(lines, 3)

        assertEquals(3, kept.size)
        assertTrue(kept.first().endsWith("line 8"), kept.first())
        assertTrue(kept.last().endsWith("line 10"), kept.last())
    }

    @Test
    fun `serial and address are masked`() {
        assertEquals("***BCD", Libre2LogMarkers.maskSerial("0M0123ABCD"))
        assertEquals("-", Libre2LogMarkers.maskSerial(null))
        assertEquals("***", Libre2LogMarkers.maskSerial("AB"))
        assertEquals("***EE:FF", Libre2LogMarkers.maskAddress("AA:BB:CC:DD:EE:FF"))
        assertEquals("-", Libre2LogMarkers.maskAddress(null))
    }
}
