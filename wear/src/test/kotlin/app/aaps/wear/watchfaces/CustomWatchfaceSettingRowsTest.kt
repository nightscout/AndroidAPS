package app.aaps.wear.watchfaces

import app.aaps.shared.impl.weardata.JsonKeyValues
import app.aaps.shared.impl.weardata.JsonKeys
import app.aaps.shared.impl.weardata.ViewKeys
import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rows of the Custom watch face's settings screen that came from the settings menu: the
 * switches of the old "Display" screen, and the two chart settings of the old "Graph" screen.
 * Only the code-based watch faces read them, so they must be on this screen, and only while the
 * loaded CWF uses them.
 *
 * Robolectric gives the real `org.json`, which `CustomWatchface.settingRows` reads the CWF with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class CustomWatchfaceSettingRowsTest {

    /** The 16 switches of the old "Display" screen, in its order. */
    private val displayKeys = listOf(
        R.string.key_show_bg, R.string.key_show_iob, R.string.key_show_detailed_iob, R.string.key_show_cob, R.string.key_show_bgi,
        R.string.key_show_delta, R.string.key_show_avg_delta, R.string.key_show_detailed_delta, R.string.key_show_direction,
        R.string.key_show_ago, R.string.key_show_uploader_battery, R.string.key_show_rig_battery, R.string.key_show_temp_basal,
        R.string.key_show_temp_target, R.string.key_show_reservoir_level, R.string.key_show_external_status
    )

    /** A CWF that shows only these views. */
    private fun cwf(vararg shown: ViewKeys): String = JSONObject().apply {
        shown.forEach { put(it.key, JSONObject().put(JsonKeys.VISIBILITY.key, JsonKeyValues.VISIBLE.key)) }
    }.toString()

    private fun keys(json: String?, systemEditor: Boolean = false): List<Int> =
        CustomWatchface.settingRows(json, systemEditor).map { it.key }

    @Test
    fun `without a CWF every display switch has a row, in the order of the old screen`() {
        assertThat(keys(null)).containsAtLeastElementsIn(displayKeys).inOrder()
        assertThat(keys(null, systemEditor = true)).containsAtLeastElementsIn(displayKeys).inOrder()
    }

    @Test
    fun `a display switch has a row only when the CWF shows its view`() {
        val rows = keys(cwf(ViewKeys.SGV, ViewKeys.COB2))

        assertThat(rows).containsAtLeast(R.string.key_show_bg, R.string.key_show_cob)
        assertThat(rows).containsNoneOf(
            R.string.key_show_iob, R.string.key_show_detailed_iob, R.string.key_show_bgi, R.string.key_show_delta, R.string.key_show_avg_delta,
            R.string.key_show_detailed_delta, R.string.key_show_direction, R.string.key_show_ago, R.string.key_show_uploader_battery,
            R.string.key_show_rig_battery, R.string.key_show_temp_basal, R.string.key_show_temp_target, R.string.key_show_reservoir_level,
            R.string.key_show_external_status
        )
    }

    @Test
    fun `detailed IOB has a row while the CWF shows the IOB or the loop status`() {
        assertThat(keys(cwf(ViewKeys.IOB2))).contains(R.string.key_show_detailed_iob)
        assertThat(keys(cwf(ViewKeys.STATUS))).contains(R.string.key_show_detailed_iob)
        assertThat(keys(cwf(ViewKeys.SGV))).doesNotContain(R.string.key_show_detailed_iob)
    }

    @Test
    fun `detailed delta has a row while the CWF shows the delta or the average delta`() {
        assertThat(keys(cwf(ViewKeys.DELTA))).contains(R.string.key_show_detailed_delta)
        assertThat(keys(cwf(ViewKeys.AVG_DELTA))).contains(R.string.key_show_detailed_delta)
        assertThat(keys(cwf(ViewKeys.SGV))).doesNotContain(R.string.key_show_detailed_delta)
    }

    @Test
    fun `BGI has a row while the CWF shows the BGI or the loop status`() {
        assertThat(keys(cwf(ViewKeys.BGI))).contains(R.string.key_show_bgi)
        assertThat(keys(cwf(ViewKeys.STATUS))).contains(R.string.key_show_bgi)
        assertThat(keys(cwf(ViewKeys.SGV))).doesNotContain(R.string.key_show_bgi)
    }

    @Test
    fun `the two chart settings have a row in both hosts while the CWF draws a chart`() {
        val chartKeys = listOf(R.string.key_highlight_basals, R.string.key_chart_time_frame)

        // The AAPS menu is the only way to these rows on a watch that cannot open the system editor
        assertThat(keys(cwf(ViewKeys.CHART), systemEditor = false)).containsAtLeastElementsIn(chartKeys).inOrder()
        assertThat(keys(cwf(ViewKeys.CHART), systemEditor = true)).containsAtLeastElementsIn(chartKeys).inOrder()
        assertThat(keys(null)).containsAtLeastElementsIn(chartKeys)
        assertThat(keys(cwf(ViewKeys.SGV), systemEditor = true)).containsNoneIn(chartKeys)
    }
}
