package app.aaps.wear.complications.circle

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import app.aaps.wear.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The age of the reading that the face writes in the BG circle, awake and on the always-on screen. It is a text
 * that the watch counts, so it is right at the moment the watch wakes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class GlucoseCircleAmbientComplicationTest {

    private val taken = 1_800_000_000_000L
    private val second = 1_000L
    private val minute = 60 * second

    private fun sut(): GlucoseCircleAmbientComplication =
        Robolectric.buildService(GlucoseCircleAmbientComplication::class.java).get().also { it.aapsLogger = AAPSLoggerTest() }

    private fun GlucoseCircleAmbientComplication.data(timeStamp: Long): LongTextComplicationData {
        val tap = PendingIntent.getActivity(this, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val store = getPreviewComplicationData().let { it.copy(bgData = it.bgData.copy(timeStamp = timeStamp)) }
        return buildComplicationData(ComplicationType.LONG_TEXT, store, tap) as LongTextComplicationData
    }

    @Test
    fun `the age starts at 0m ago, as on the phone, and is in whole minutes rounded down`() {
        val sut = sut()
        val age = sut.data(taken).title!!
        fun at(ageMs: Long): String = age.getTextAt(sut.resources, Instant.ofEpochMilli(taken + ageMs)).toString()

        // Not the system's word "Now": it does not go with the "ago" after it
        assertThat(at(20 * second)).isEqualTo("0m ago")
        assertThat(at(59 * second)).isEqualTo("0m ago")
        assertThat(at(minute + second)).isEqualTo("1m ago")
        assertThat(at(3 * minute + 59 * second)).isEqualTo("3m ago")
        assertThat(at(4 * minute + second)).isEqualTo("4m ago")
    }

    @Test
    fun `an old reading counts on in hours`() {
        val sut = sut()
        val age = sut.data(taken).title!!

        assertThat(age.getTextAt(sut.resources, Instant.ofEpochMilli(taken + 3 * 60 * minute + minute)).toString()).isEqualTo("3h ago")
    }

    @Test
    fun `before the first reading there is no age`() {
        assertThat(sut().data(timeStamp = 0L).title).isNull()
    }

    @Test
    fun `the reading is the text, for the face to write on the always-on screen`() {
        val sut = sut()
        val data = sut.data(taken)

        assertThat(data.text.getTextAt(sut.resources, Instant.ofEpochMilli(taken)).toString())
            .isEqualTo(sut.getPreviewComplicationData().bgData.sgvString)
        assertThat(data.smallImage).isNotNull()
    }
}
