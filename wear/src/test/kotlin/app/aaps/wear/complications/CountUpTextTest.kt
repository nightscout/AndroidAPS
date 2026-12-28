package app.aaps.wear.complications

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The age of a reading that the watch counts by itself (`buildCountUpText`). The system rounds a time difference
 * up, and the complications must show whole minutes rounded down, as the phone does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class CountUpTextTest {

    private val reading = 1_800_000_000_000L
    private val second = 1_000L
    private val minute = 60 * second

    private val sut: SgvComplication = Robolectric.buildService(SgvComplication::class.java).get()

    /** What the watch shows for a reading that is [ageMs] old. */
    private fun shown(ageMs: Long): String =
        sut.buildCountUpText(reading, "^1").getTextAt(sut.resources, Instant.ofEpochMilli(reading + ageMs)).toString()

    @Test
    fun `the age is in whole minutes, rounded down`() {
        assertThat(shown(minute + second)).isEqualTo("1m")
        // With a shift of 30 s this was "3m": half a minute ahead of the phone
        assertThat(shown(2 * minute + 30 * second)).isEqualTo("2m")
        assertThat(shown(2 * minute + 59 * second)).isEqualTo("2m")
        assertThat(shown(3 * minute + second)).isEqualTo("3m")
    }

    @Test
    fun `a 5 minute sensor reads 6m only when its next reading is a full minute late`() {
        assertThat(shown(5 * minute + 20 * second)).isEqualTo("5m")
        assertThat(shown(5 * minute + 59 * second)).isEqualTo("5m")
        assertThat(shown(6 * minute + second)).isEqualTo("6m")
    }

    @Test
    fun `a reading younger than one minute reads Now`() {
        // The system writes this word for a time before the start of the count, in the language of the watch
        assertThat(shown(5 * second)).isEqualTo("Now")
        assertThat(shown(59 * second)).isEqualTo("Now")
    }
}
