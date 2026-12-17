package app.aaps.plugins.source.libre2.logs

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The order of the lines on the sensor log screen. */
class Libre2LogEntriesTest {

    @Test
    fun `the newest line comes first`() {
        val lines = listOf(
            "10:00:00.001 [main] I/LIBRE2: first",
            "10:00:00.002 [main] I/LIBRE2: second",
            "10:00:00.003 [main] I/LIBRE2: third",
        )

        assertThat(Libre2LogEntries.newestFirst(lines).map { it.text }).containsExactly(
            "10:00:00.003 [main] I/LIBRE2: third",
            "10:00:00.002 [main] I/LIBRE2: second",
            "10:00:00.001 [main] I/LIBRE2: first",
        ).inOrder()
    }

    @Test
    fun `a stack trace stays under its line when the order is turned`() {
        val lines = listOf(
            "10:00:00.001 [main] E/LIBRE2: LIBRE2_ERROR: failed",
            "java.io.IOException: link closed",
            "\tat app.aaps.Some.place(Some.kt:12)",
            "10:00:00.002 [main] I/LIBRE2: next",
        )

        val entries = Libre2LogEntries.newestFirst(lines)

        assertThat(entries).hasSize(2)
        assertThat(entries[0].text).isEqualTo("10:00:00.002 [main] I/LIBRE2: next")
        assertThat(entries[1].text).isEqualTo(
            "10:00:00.001 [main] E/LIBRE2: LIBRE2_ERROR: failed\n" +
                "java.io.IOException: link closed\n" +
                "\tat app.aaps.Some.place(Some.kt:12)"
        )
    }

    @Test
    fun `a line without the usual start at the top is kept as its own entry`() {
        // The reader can start in the middle of a stack trace.
        val lines = listOf(
            "\tat app.aaps.Some.place(Some.kt:12)",
            "10:00:00.001 [main] I/LIBRE2: next",
        )

        assertThat(Libre2LogEntries.newestFirst(lines).map { it.text }).containsExactly(
            "10:00:00.001 [main] I/LIBRE2: next",
            "\tat app.aaps.Some.place(Some.kt:12)",
        ).inOrder()
    }

    @Test
    fun `the same line two times still gives different keys`() {
        // A lazy list stops the app on two equal keys.
        val line = "10:00:00.001 [main] I/LIBRE2: the same"

        assertThat(Libre2LogEntries.newestFirst(listOf(line, line)).map { it.key }.toSet()).hasSize(2)
    }

    @Test
    fun `no lines give no entries`() {
        assertThat(Libre2LogEntries.newestFirst(emptyList())).isEmpty()
    }
}
