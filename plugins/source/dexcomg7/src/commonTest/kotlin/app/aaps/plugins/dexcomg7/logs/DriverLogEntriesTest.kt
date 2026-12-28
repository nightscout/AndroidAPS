package app.aaps.plugins.dexcomg7.logs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The order of the lines on the log screens. */
class DriverLogEntriesTest {

    @Test
    fun `the newest line comes first`() {
        val lines = listOf(
            "10:00:00.001 [main] I/DEXCOM_G7: first",
            "10:00:00.002 [main] I/DEXCOM_G7: second",
            "10:00:00.003 [main] I/DEXCOM_G7: third",
        )

        assertEquals(listOf("10:00:00.003 [main] I/DEXCOM_G7: third",
            "10:00:00.002 [main] I/DEXCOM_G7: second",
            "10:00:00.001 [main] I/DEXCOM_G7: first",), DriverLogEntries.newestFirst(lines).map { it.text })
    }

    @Test
    fun `a stack trace stays under its line when the order is turned`() {
        val lines = listOf(
            "10:00:00.001 [main] E/DEXCOM_G7: DEXCOM_G7_ERROR: the handshake stopped",
            "java.io.IOException: link closed",
            "\tat app.aaps.Some.place(Some.kt:12)",
            "10:00:00.002 [main] I/DEXCOM_G7: next",
        )

        val entries = DriverLogEntries.newestFirst(lines)

        assertEquals(2, entries.size)
        assertEquals("10:00:00.002 [main] I/DEXCOM_G7: next", entries[0].text)
        assertEquals("10:00:00.001 [main] E/DEXCOM_G7: DEXCOM_G7_ERROR: the handshake stopped\n" +
                "java.io.IOException: link closed\n" +
                "\tat app.aaps.Some.place(Some.kt:12)", entries[1].text)
    }

    @Test
    fun `a line without the usual start at the top is kept as a line of its own`() {
        // The reader may start in the middle of a stack trace whose first line it cut off.
        val lines = listOf(
            "\tat app.aaps.Some.place(Some.kt:12)",
            "10:00:00.001 [main] I/DEXCOM_G7: next",
        )

        val entries = DriverLogEntries.newestFirst(lines)

        assertEquals(listOf("10:00:00.001 [main] I/DEXCOM_G7: next",
            "\tat app.aaps.Some.place(Some.kt:12)",), entries.map { it.text })
    }

    @Test
    fun `the same line twice still gives keys that differ`() {
        // A lazy list stops the app on two equal keys.
        val line = "10:00:00.001 [main] I/DEXCOM_G7: the same"

        val entries = DriverLogEntries.newestFirst(listOf(line, line))

        assertEquals(2, entries.map { it.key }.toSet().size)
    }

    @Test
    fun `no lines give no entries`() {
        assertTrue(DriverLogEntries.newestFirst(emptyList()).isEmpty())
    }
}
