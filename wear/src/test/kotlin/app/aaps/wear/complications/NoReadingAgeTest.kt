package app.aaps.wear.complications

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.interaction.utils.DisplayFormat
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import app.aaps.wear.data.ComplicationData as ComplicationStore

/**
 * Issue #5893: before the first reading comes from the phone, the stored reading has the time stamp 0. A
 * complication that counts the age from it shows the time from 1970 ("20699d"). It must show no age then.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class NoReadingAgeTest {

    /** The data of a watch that has no reading: all time stamps are 0 */
    private val noReading = ComplicationStore()

    private fun <T : ModernBaseComplicationProviderService> service(type: Class<T>): T =
        Robolectric.buildService(type).get().also {
            it.aapsLogger = AAPSLoggerTest()
            it.displayFormat = DisplayFormat(mock(), it)
        }

    private fun shortText(sut: ModernBaseComplicationProviderService, data: ComplicationStore): ShortTextComplicationData =
        sut.buildComplicationData(ComplicationType.SHORT_TEXT, data, pendingIntent(sut)) as ShortTextComplicationData

    private fun longText(sut: ModernBaseComplicationProviderService, data: ComplicationStore): LongTextComplicationData =
        sut.buildComplicationData(ComplicationType.LONG_TEXT, data, pendingIntent(sut)) as LongTextComplicationData

    private fun pendingIntent(sut: ModernBaseComplicationProviderService): PendingIntent =
        PendingIntent.getActivity(sut, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)

    @Test
    fun `the count is null without a reading and counts with one`() {
        val sut = service(SgvComplication::class.java)

        assertThat(sut.buildCountUpTextOrNull(0L, "^1")).isNull()
        assertThat(sut.buildCountUpTextOrNull(READING, "^1")).isNotNull()
    }

    @Test
    fun `the long status lines count the age of a reading`() {
        val long = service(LongStatusComplication::class.java)
        val flipped = service(LongStatusFlippedComplication::class.java)
        val reading = noReading.copy(bgData = noReading.bgData.copy(timeStamp = READING))

        assertThat(longText(long, reading).text).isInstanceOf(TimeDifferenceComplicationText::class.java)
        assertThat(longText(flipped, reading).text).isInstanceOf(TimeDifferenceComplicationText::class.java)
    }

    @Test
    fun `the glucose complications have no age title without a reading`() {
        assertThat(shortText(service(SgvComplication::class.java), noReading).title).isNull()
        assertThat(shortText(service(SgvLargeComplication::class.java), noReading).title).isNull()
        assertThat(shortText(service(SgvComplicationExt1::class.java), noReading).title).isNull()
        assertThat(shortText(service(SgvComplicationExt2::class.java), noReading).title).isNull()
    }

    @Test
    fun `the glucose complications count the age of a reading`() {
        val sgv = service(SgvComplication::class.java)
        val large = service(SgvLargeComplication::class.java)
        val ext1 = service(SgvComplicationExt1::class.java)
        val ext2 = service(SgvComplicationExt2::class.java)

        val readings = noReading.copy(
            bgData = noReading.bgData.copy(timeStamp = READING),
            bgData1 = noReading.bgData1.copy(timeStamp = READING),
            bgData2 = noReading.bgData2.copy(timeStamp = READING)
        )

        assertThat(shortText(sgv, readings).title).isInstanceOf(TimeDifferenceComplicationText::class.java)
        assertThat(shortText(large, readings).title).isInstanceOf(TimeDifferenceComplicationText::class.java)
        assertThat(shortText(ext1, readings).title).isInstanceOf(TimeDifferenceComplicationText::class.java)
        assertThat(shortText(ext2, readings).title).isInstanceOf(TimeDifferenceComplicationText::class.java)
    }

    @Test
    fun `the long status lines have no age without a reading`() {
        val long = service(LongStatusComplication::class.java)
        val flipped = service(LongStatusFlippedComplication::class.java)

        val longLine = longText(long, noReading).text
        val flippedLine = longText(flipped, noReading).text

        assertThat(longLine).isInstanceOf(PlainComplicationText::class.java)
        assertThat(flippedLine).isInstanceOf(PlainComplicationText::class.java)
        // The rest of the line is there: the glucose placeholder and the delta placeholder
        assertThat(longLine.getTextAt(long.resources, Instant.now()).toString()).contains("----- --")
        assertThat(flippedLine.getTextAt(flipped.resources, Instant.now()).toString()).contains("----- --")
    }

    private companion object {

        /** The time of a reading */
        const val READING = 1_800_000_000_000L
    }
}
