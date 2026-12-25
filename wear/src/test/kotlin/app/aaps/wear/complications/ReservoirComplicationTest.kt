package app.aaps.wear.complications

import android.app.PendingIntent
import android.content.Intent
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class ReservoirComplicationTest {

    private fun sut(): ReservoirComplication =
        Robolectric.buildService(ReservoirComplication::class.java).get().also { it.aapsLogger = AAPSLoggerTest() }

    @Test
    fun `preview builds a ranged-value complication for the sample reservoir`() {
        val data = sut().getPreviewData(ComplicationType.RANGED_VALUE) as RangedValueComplicationData
        assertThat(data.value).isEqualTo(120f)
        assertThat(data.max).isEqualTo(200f)
    }

    @Test
    fun `preview builds a short-text complication for the sample reservoir`() {
        assertThat(sut().getPreviewData(ComplicationType.SHORT_TEXT)).isInstanceOf(ShortTextComplicationData::class.java)
    }

    @Test
    fun `an unsupported complication type yields null`() {
        assertThat(sut().getPreviewData(ComplicationType.LONG_TEXT)).isNull()
    }

    @Test
    fun `a pump with no known size has one range of 200 U`() {
        assertThat(ReservoirComplication.rangeMax()).isEqualTo(200f)
    }

    @Test
    fun `the bar does not go up while the insulin goes down`() {
        // Before, the range was 300 U above 200 U: 67 % at 201 U, then full at 200 U
        val service = sut()
        val tap = PendingIntent.getActivity(service, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        fun shareAt(units: Double): Float {
            val store = service.getPreviewComplicationData().let { it.copy(statusData = it.statusData.copy(reservoir = units, reservoirRangeMax = -1.0)) }
            val data = service.buildComplicationData(ComplicationType.RANGED_VALUE, store, tap) as RangedValueComplicationData
            return data.value / data.max
        }

        assertThat(shareAt(260.0)).isEqualTo(1f)
        assertThat(shareAt(201.0)).isAtLeast(shareAt(200.0))
        assertThat(shareAt(200.0)).isGreaterThan(shareAt(150.0))
    }

    @Test
    fun `a patch pump's bar is measured against what it can measure, so 50+ is full`() {
        assertThat(ReservoirComplication.rangeMax(measurable = 50f)).isEqualTo(50f)
        // Not known, as from an older phone
        assertThat(ReservoirComplication.rangeMax(measurable = -1f)).isEqualTo(200f)
    }
}
