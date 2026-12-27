package app.aaps.wear.complications

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.aaps.wear.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class TargetComplicationTest {

    private val minute = 60_000L

    private fun sut(): TargetComplication =
        Robolectric.buildService(TargetComplication::class.java).get().also { it.aapsLogger = AAPSLoggerTest() }

    /** The data for a target with [left] ms of [total] ms to go; [left] below 0 is no temp target. */
    private fun TargetComplication.build(type: ComplicationType, left: Long, total: Long = -1L): ComplicationData? {
        val tap = PendingIntent.getActivity(this, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val store = getPreviewComplicationData().let { it.copy(statusData = it.statusData.copy(tempTargetDuration = left, tempTargetTotalDuration = total)) }
        return buildComplicationData(type, store, tap)
    }

    @Test
    fun `preview builds a short-text complication for the sample target`() {
        val data = sut().getPreviewData(ComplicationType.SHORT_TEXT)

        assertThat(data).isInstanceOf(ShortTextComplicationData::class.java)
    }

    @Test
    fun `preview builds a bar with the share of the time that is left`() {
        val sut = sut()
        val data = sut.getPreviewData(ComplicationType.RANGED_VALUE) as RangedValueComplicationData

        // 90 of 120 minutes
        assertThat(data.value / data.max).isEqualTo(0.75f)
        assertThat(data.min).isEqualTo(0f)
        assertThat(data.text?.getTextAt(sut.resources, Instant.now()).toString()).isEqualTo("6.6")
    }

    @Test
    fun `an unsupported complication type yields null`() {
        assertThat(sut().getPreviewData(ComplicationType.LONG_TEXT)).isNull()
    }

    @Test
    fun `the sample preview data carries an active temp target`() {
        val preview = sut().getPreviewComplicationData()

        assertThat(preview.statusData.tempTarget).isEqualTo("6.6")
        assertThat(preview.statusData.tempTargetDuration).isEqualTo(90 * 60_000L)
    }

    @Test
    fun `tapping the target complication opens the temp target screen`() {
        assertThat(sut().getComplicationAction()).isEqualTo(ComplicationAction.TEMP_TARGET)
    }

    @Test
    fun `the provider canonical name identifies this complication`() {
        assertThat(sut().getProviderCanonicalName()).contains("TargetComplication")
    }

    @Test
    fun `the bar empties as the temp target goes to its end`() {
        val total = 60 * minute

        assertThat(TargetComplication.shareLeft(leftMs = total, totalMs = total)).isEqualTo(1f)
        assertThat(TargetComplication.shareLeft(leftMs = 30 * minute, totalMs = total)).isEqualTo(0.5f)
        assertThat(TargetComplication.shareLeft(leftMs = 0, totalMs = total)).isEqualTo(0f)
    }

    @Test
    fun `the bar is empty without a temp target`() {
        assertThat(TargetComplication.shareLeft(leftMs = -1, totalMs = -1)).isEqualTo(0f)
    }

    @Test
    fun `the bar is empty when an older phone does not send the full length`() {
        assertThat(TargetComplication.shareLeft(leftMs = 30 * minute, totalMs = -1)).isEqualTo(0f)
    }

    @Test
    fun `the bar is not more than full`() {
        // The clocks of the phone and of the record can differ by a little
        assertThat(TargetComplication.shareLeft(leftMs = 61 * minute, totalMs = 60 * minute)).isEqualTo(1f)
    }

    @Test
    fun `the bar stays full for a temp target without an end`() {
        // A scene without a duration: the end of its target is the largest number there is
        val left = Long.MAX_VALUE - 1_800_000_000_000L

        assertThat(TargetComplication.shareLeft(leftMs = left, totalMs = Long.MAX_VALUE)).isEqualTo(1f)
        assertThat(TargetComplication.hasEnd(left)).isFalse()
    }

    @Test
    fun `with a temp target the bar has the time that is left as its title and no icon`() {
        val sut = sut()
        val data = sut.build(ComplicationType.RANGED_VALUE, left = 90 * minute, total = 120 * minute) as RangedValueComplicationData

        assertThat(data.title?.getTextAt(sut.resources, Instant.now()).toString()).isEqualTo("1h 30'")
        assertThat(data.monochromaticImage).isNull()
    }

    @Test
    fun `without a temp target the bar has the icon and no title`() {
        val data = sut().build(ComplicationType.RANGED_VALUE, left = -1) as RangedValueComplicationData

        assertThat(data.title).isNull()
        assertThat(data.monochromaticImage).isNotNull()
        assertThat(data.value).isEqualTo(0f)
    }

    @Test
    fun `a temp target without an end shows no time, in both forms`() {
        val sut = sut()
        val left = Long.MAX_VALUE - 1_800_000_000_000L
        val bar = sut.build(ComplicationType.RANGED_VALUE, left = left, total = Long.MAX_VALUE) as RangedValueComplicationData
        val text = sut.build(ComplicationType.SHORT_TEXT, left = left, total = Long.MAX_VALUE) as ShortTextComplicationData

        assertThat(bar.title).isNull()
        assertThat(bar.monochromaticImage).isNotNull()
        assertThat(text.title).isNull()
        assertThat(text.monochromaticImage).isNotNull()
    }

    @Test
    fun `the short text is as before - the time that is left with a temp target, the icon without one`() {
        val sut = sut()
        val withTarget = sut.build(ComplicationType.SHORT_TEXT, left = 45 * minute, total = 60 * minute) as ShortTextComplicationData
        val without = sut.build(ComplicationType.SHORT_TEXT, left = -1) as ShortTextComplicationData

        assertThat(withTarget.title?.getTextAt(sut.resources, Instant.now()).toString()).isEqualTo("45'")
        assertThat(withTarget.monochromaticImage).isNull()
        assertThat(without.title).isNull()
        assertThat(without.monochromaticImage).isNotNull()
    }
}
