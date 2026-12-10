package app.aaps.pump.omnipod.dash.ui.compose

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.dash.R
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import app.aaps.pump.omnipod.common.R as CommonR

internal class PodFaultTextTest {

    private val titles = mapOf(
        PdmFaultCategory.RESERVOIR_EMPTY to R.string.omnipod_dash_fault_title_reservoir_empty,
        PdmFaultCategory.AUTO_OFF to R.string.omnipod_dash_fault_title_auto_off,
        PdmFaultCategory.POD_EXPIRED to R.string.omnipod_dash_fault_title_pod_expired,
        PdmFaultCategory.OCCLUDED to R.string.omnipod_dash_fault_title_occluded,
        PdmFaultCategory.POD_ERROR to R.string.omnipod_dash_fault_title_pod_error
    )

    @Test
    fun eachFaultCategoryHasItsOwnPdmTitle() {
        titles.forEach { (category, title) ->
            assertThat(DashPodFaultTexts.title(category)).isEqualTo(TextRef.AndroidRes(title))
        }
    }

    /** No "Check your BG" for an occlusion: AAPS reads the CGM all the time. Every fault has the same text. */
    @Test
    fun everyFaultHasTheSameText() {
        PdmFaultCategory.entries.forEach { category ->
            assertThat(DashPodFaultTexts.text(category, null)).isEqualTo(TextRef.AndroidRes(CommonR.string.omnipod_common_fault_text))
            assertThat(DashPodFaultTexts.text(category, "ref")).isEqualTo(TextRef.AndroidRes(CommonR.string.omnipod_common_fault_text_ref, listOf("ref")))
        }
    }

    @Test
    fun theOverviewShowsTitleThenTextWithTheRef() {
        val rh = mock<ResourceHelper>()
        whenever(rh.gs(any<TextRef>())).thenAnswer { (it.getArgument<TextRef>(0) as TextRef.AndroidRes).let { ref -> "${ref.id} ${ref.args}" } }
        whenever(rh.gs(eq(CommonR.string.omnipod_common_pdm_notification_format), any(), any())).thenAnswer { "${it.arguments[1]}|${it.arguments[2]}" }

        assertThat(PdmFaultCategory.POD_EXPIRED.notificationText(rh, "ref"))
            .isEqualTo("${R.string.omnipod_dash_fault_title_pod_expired} []|${CommonR.string.omnipod_common_fault_text_ref} [ref]")
    }
}
