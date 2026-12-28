package app.aaps.plugins.source.libre2.platform

import app.aaps.plugins.source.libre2.Libre2LogMarkers
import app.aaps.plugins.source.libre2.logs.Libre2LogReader
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** The log file of the app, as the sensor log screen reads it. */
class AndroidLibre2AppLogTest {

    @Test
    fun `a whole small file is read, and a big one only from its end`(@TempDir folder: File) {
        val file = File(folder, AndroidLibre2AppLog.CURRENT_FILE)
        val log = AndroidLibre2AppLog { folder.path }
        file.writeText("first line\nsecond line\nthird line\n")

        assertThat(log.lastLines(1024L)).containsAtLeast("first line", "third line")

        // Reading from an offset starts in the middle of a line, so that half line is dropped.
        val fromTheEnd = log.lastLines(15L)
        assertThat(fromTheEnd).doesNotContain("first line")
        assertThat(fromTheEnd).contains("third line")
    }

    @Test
    fun `no file gives no lines`(@TempDir folder: File) {
        assertThat(Libre2LogReader.read(AndroidLibre2AppLog { folder.path })).isEmpty()
    }

    @Test
    fun `reads the Libre 2 lines back out of a real file`(@TempDir folder: File) {
        File(folder, AndroidLibre2AppLog.CURRENT_FILE).writeText(
            "10:00:00.001 [main] I/${Libre2LogMarkers.TAG}: ${Libre2LogMarkers.SESSION}: [***BCD] connected\n" +
                "10:00:00.002 [main] I/SomethingElse: ignore me\n" +
                "10:00:00.003 [main] I/${Libre2LogMarkers.TAG}: ${Libre2LogMarkers.BG}: [***BCD] mgdl=112\n"
        )

        val all = Libre2LogReader.read(AndroidLibre2AppLog { folder.path })

        assertThat(all).hasSize(2)
        assertThat(all.first()).contains("LIBRE2_SESSION")
        assertThat(all.last()).contains("LIBRE2_BG")
    }
}
