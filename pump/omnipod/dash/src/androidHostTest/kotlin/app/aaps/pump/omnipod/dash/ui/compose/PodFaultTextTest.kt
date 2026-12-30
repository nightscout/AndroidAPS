package app.aaps.pump.omnipod.dash.ui.compose

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.dash.OmnipodDashStrings
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

internal class PodFaultTextTest {

    private val titles = mapOf(
        PdmFaultCategory.RESERVOIR_EMPTY to OmnipodDashStrings.omnipod_dash_fault_title_reservoir_empty,
        PdmFaultCategory.AUTO_OFF to OmnipodDashStrings.omnipod_dash_fault_title_auto_off,
        PdmFaultCategory.POD_EXPIRED to OmnipodDashStrings.omnipod_dash_fault_title_pod_expired,
        PdmFaultCategory.OCCLUDED to OmnipodDashStrings.omnipod_dash_fault_title_occluded,
        PdmFaultCategory.POD_ERROR to OmnipodDashStrings.omnipod_dash_fault_title_pod_error
    )

    @Test
    fun eachFaultCategoryHasItsOwnPdmTitle() {
        titles.forEach { (category, title) ->
            assertThat(DashPodFaultTexts.title(category)).isEqualTo(title)
        }
    }

    /** The text is the same for every fault (no "Check your BG" for an occlusion: AAPS reads the CGM all the time), so only the ref matters. */
    @Test
    fun theTextHasTheRefWhenThereIsOne() {
        assertThat(DashPodFaultTexts.text(PdmFaultCategory.OCCLUDED, null)).isEqualTo(OmnipodCommonStrings.omnipod_common_fault_text)
        assertThat(DashPodFaultTexts.text(PdmFaultCategory.OCCLUDED, "ref")).isEqualTo(OmnipodCommonStrings.omnipod_common_fault_text_ref.withArgs("ref"))
    }

    @Test
    fun theOverviewShowsTitleThenTextWithTheRef() {
        val rh = mock<ResourceHelper>()
        whenever(rh.gs(any<TextRef>())).thenAnswer { (it.getArgument<TextRef>(0) as TextRef.Named).let { ref -> "${ref.name} ${ref.args}" } }
        whenever(rh.gs(eq(OmnipodCommonStrings.omnipod_common_pdm_notification_format), any(), any())).thenAnswer { "${it.arguments[1]}|${it.arguments[2]}" }

        assertThat(PdmFaultCategory.POD_EXPIRED.notificationText(rh, "ref"))
            .isEqualTo("omnipod_dash_fault_title_pod_expired []|omnipod_common_fault_text_ref [ref]")
    }
}
