package app.aaps.wear.complications

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationType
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
internal class OverviewCobComplicationTest {

    private fun sut(): OverviewCobComplication =
        Robolectric.buildService(OverviewCobComplication::class.java).get().also { it.aapsLogger = AAPSLoggerTest() }

    @Test
    fun `carbs for later are split off the COB number`() {
        assertThat(OverviewCobComplication.splitCob("70(45)g")).isEqualTo("70" to 45)
    }

    @Test
    fun `COB without carbs for later has no later amount`() {
        assertThat(OverviewCobComplication.splitCob("70g")).isEqualTo("70" to null)
    }

    @Test
    fun `unknown COB keeps its dashes`() {
        assertThat(OverviewCobComplication.splitCob("--g")).isEqualTo("--" to null)
    }

    @Test
    fun `a text in another form is kept whole`() {
        assertThat(OverviewCobComplication.splitCob("")).isEqualTo("" to null)
        assertThat(OverviewCobComplication.splitCob("12 carbs")).isEqualTo("12 carbs" to null)
    }

    @Test
    fun `the text is the COB number and the title is empty without carbs for later`() {
        val sut = sut()
        val now = Instant.now()
        val data = sut.getPreviewData(ComplicationType.SHORT_TEXT) as ShortTextComplicationData

        assertThat(data.text.getTextAt(sut.resources, now).toString()).isEqualTo("15")
        assertThat(data.title?.getTextAt(sut.resources, now).toString()).isEmpty()
    }

    @Test
    fun `without data from the phone the number is two dashes, and no carbs for later are shown`() {
        val sut = sut()
        val now = Instant.now()
        val tap = PendingIntent.getActivity(sut, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        val store = sut.getPreviewComplicationData().let { it.copy(statusData = it.statusData.copy(cob = "70(45)g")) }
        val data = sut.buildNoSyncComplicationData(ComplicationType.SHORT_TEXT, store, tap) as ShortTextComplicationData

        assertThat(data.text.getTextAt(sut.resources, now).toString()).isEqualTo("--")
        assertThat(data.title?.getTextAt(sut.resources, now).toString()).isEmpty()
    }

    @Test
    fun `an unsupported complication type yields null`() {
        assertThat(sut().getPreviewData(ComplicationType.RANGED_VALUE)).isNull()
    }

    @Test
    fun `a tap opens the wizard, as on the other COB complication`() {
        assertThat(sut().getComplicationAction()).isEqualTo(ComplicationAction.WIZARD)
    }

    @Test
    fun `the provider canonical name identifies this complication`() {
        assertThat(sut().getProviderCanonicalName()).contains("OverviewCobComplication")
    }
}
