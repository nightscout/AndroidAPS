package app.aaps.wear.tile

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The age text of the BG graph tile. Issue #5893: without a reading the tile showed the minutes from 1970. */
internal class ReadingAgeMinutesTest {

    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    @Test
    fun `there is no age without a reading`() {
        assertThat(readingAgeMinutes(timeStamp = 0L, now = now)).isNull()
    }

    @Test
    fun `the age of a reading is in whole minutes, rounded down`() {
        assertThat(readingAgeMinutes(now, now)).isEqualTo(0L)
        assertThat(readingAgeMinutes(now - minute + 1, now)).isEqualTo(0L)
        assertThat(readingAgeMinutes(now - 4 * minute - 59_000, now)).isEqualTo(4L)
        assertThat(readingAgeMinutes(now - 12 * minute, now)).isEqualTo(12L)
    }
}
