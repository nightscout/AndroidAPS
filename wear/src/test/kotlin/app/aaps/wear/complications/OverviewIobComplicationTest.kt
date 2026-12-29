package app.aaps.wear.complications

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class OverviewIobComplicationTest {

    private fun sut(): OverviewIobComplication =
        Robolectric.buildService(OverviewIobComplication::class.java).get().also { it.aapsLogger = AAPSLoggerTest() }

    @Test
    fun `the number is the text and the unit is the title, so the face can show the unit apart`() {
        val sut = sut()
        val resources = sut.resources
        val now = Instant.now()
        val data = sut.getPreviewData(ComplicationType.SHORT_TEXT) as ShortTextComplicationData

        assertThat(data.text.getTextAt(resources, now).toString()).isEqualTo("1.2")
        assertThat(data.title?.getTextAt(resources, now).toString()).isEqualTo(resources.getString(R.string.insulin_unit_short))
    }

    @Test
    fun `without data from the phone the number is two dashes, and the unit stays`() {
        val sut = sut()
        val now = Instant.now()
        val tap = PendingIntent.getActivity(sut, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val data = sut.buildNoSyncComplicationData(ComplicationType.SHORT_TEXT, sut.getPreviewComplicationData(), tap) as ShortTextComplicationData

        assertThat(data.text.getTextAt(sut.resources, now).toString()).isEqualTo("--")
        assertThat(data.title?.getTextAt(sut.resources, now).toString()).isEqualTo(sut.resources.getString(R.string.insulin_unit_short))
    }

    @Test
    fun `an unsupported complication type yields null`() {
        assertThat(sut().getPreviewData(ComplicationType.RANGED_VALUE)).isNull()
    }

    @Test
    fun `a tap opens the bolus wizard, as on the other IOB complication`() {
        assertThat(sut().getComplicationAction()).isEqualTo(ComplicationAction.BOLUS)
    }

    @Test
    fun `the provider canonical name identifies this complication`() {
        assertThat(sut().getProviderCanonicalName()).contains("OverviewIobComplication")
    }
}
