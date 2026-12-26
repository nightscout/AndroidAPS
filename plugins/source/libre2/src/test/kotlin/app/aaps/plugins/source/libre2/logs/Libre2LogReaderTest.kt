package app.aaps.plugins.source.libre2.logs

import app.aaps.plugins.source.libre2.Libre2LogMarkers
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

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

        assertThat(Libre2LogReader.keep(lines, 100))
            .containsExactly("10:00:00.002 [main] I/LIBRE2: LIBRE2_SESSION: [***BCD] streaming")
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

        assertThat(kept).hasSize(3)
        assertThat(kept[1]).isEqualTo("java.io.IOException: disk full")
        assertThat(kept).doesNotContain("java.lang.IllegalStateException: not ours either")
    }

    @Test
    fun `when there are too many lines the newest are kept`() {
        val lines = (1..10).map { "10:00:00.00$it [main] I/LIBRE2: line $it" }

        val kept = Libre2LogReader.keep(lines, 3)

        assertThat(kept).hasSize(3)
        assertThat(kept.first()).endsWith("line 8")
        assertThat(kept.last()).endsWith("line 10")
    }

    @Test
    fun `a whole small file is read, and a big one only from its end`(@TempDir folder: File) {
        val file = File(folder, Libre2LogReader.CURRENT_FILE)
        file.writeText("first line\nsecond line\nthird line\n")

        assertThat(Libre2LogReader.tail(file, 1024L)).containsAtLeast("first line", "third line")

        // Reading from an offset starts in the middle of a line, so that half line is dropped.
        val fromTheEnd = Libre2LogReader.tail(file, 15L)
        assertThat(fromTheEnd).doesNotContain("first line")
        assertThat(fromTheEnd).contains("third line")
    }

    @Test
    fun `no file gives no lines`(@TempDir folder: File) {
        assertThat(Libre2LogReader.read(folder.absolutePath)).isEmpty()
    }

    @Test
    fun `reads the Libre 2 lines back out of a real file`(@TempDir folder: File) {
        File(folder, Libre2LogReader.CURRENT_FILE).writeText(
            "10:00:00.001 [main] I/${Libre2LogMarkers.TAG}: ${Libre2LogMarkers.SESSION}: [***BCD] connected\n" +
                "10:00:00.002 [main] I/SomethingElse: ignore me\n" +
                "10:00:00.003 [main] I/${Libre2LogMarkers.TAG}: ${Libre2LogMarkers.BG}: [***BCD] mgdl=112\n"
        )

        val all = Libre2LogReader.read(folder.absolutePath)

        assertThat(all).hasSize(2)
        assertThat(all.first()).contains("LIBRE2_SESSION")
        assertThat(all.last()).contains("LIBRE2_BG")
    }

    @Test
    fun `serial and address are masked`() {
        assertThat(Libre2LogMarkers.maskSerial("0M0123ABCD")).isEqualTo("***BCD")
        assertThat(Libre2LogMarkers.maskSerial(null)).isEqualTo("-")
        assertThat(Libre2LogMarkers.maskSerial("AB")).isEqualTo("***")
        assertThat(Libre2LogMarkers.maskAddress("AA:BB:CC:DD:EE:FF")).isEqualTo("***EE:FF")
        assertThat(Libre2LogMarkers.maskAddress(null)).isEqualTo("-")
    }
}
