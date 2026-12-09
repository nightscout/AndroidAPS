package app.aaps.pump.omnipod.omnipod5.ui.compose

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.omnipod5.R
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import app.aaps.pump.omnipod.common.R as CommonR

internal class PodFaultTextTest {

    private val titles = mapOf(
        PdmFaultCategory.RESERVOIR_EMPTY to R.string.omnipod_o5_fault_title_reservoir_empty,
        PdmFaultCategory.AUTO_OFF to R.string.omnipod_o5_fault_title_auto_off,
        PdmFaultCategory.POD_EXPIRED to R.string.omnipod_o5_fault_title_pod_expired,
        PdmFaultCategory.OCCLUDED to R.string.omnipod_o5_fault_title_occluded,
        PdmFaultCategory.POD_ERROR to R.string.omnipod_o5_fault_title_pod_error
    )

    @Test
    fun eachFaultCategoryHasItsOwnTitle() {
        titles.forEach { (category, title) ->
            assertThat(O5PodFaultTexts.title(category)).isEqualTo(TextRef.AndroidRes(title))
        }
    }

    /** As in the Omnipod 5 app: only "Pod Expired" and "Pod Error" show the Ref code. */
    @Test
    fun onlyAnExpiredPodAndAPodErrorShowTheRef() {
        PdmFaultCategory.entries.forEach { category ->
            val withRef = category == PdmFaultCategory.POD_EXPIRED || category == PdmFaultCategory.POD_ERROR
            val text = O5PodFaultTexts.text(category, "ref") as TextRef.AndroidRes
            assertThat(text.args).isEqualTo(if (withRef) listOf("ref") else emptyList<Any>())
        }
    }

    @Test
    fun aFaultWithoutARefHasTheTextWithoutIt() {
        assertThat(O5PodFaultTexts.text(PdmFaultCategory.POD_ERROR, null)).isEqualTo(TextRef.AndroidRes(CommonR.string.omnipod_common_fault_text))
    }

    @Test
    fun anEmptyReservoirAndAnOcclusionHaveTheSameTextAsTheOtherFaults() {
        // No "Pod empty" line: the title says it already
        assertThat(O5PodFaultTexts.text(PdmFaultCategory.RESERVOIR_EMPTY, "ref")).isEqualTo(TextRef.AndroidRes(CommonR.string.omnipod_common_fault_text))
        // No "Check your BG" for an occlusion: AAPS reads the CGM all the time
        assertThat(O5PodFaultTexts.text(PdmFaultCategory.OCCLUDED, "ref")).isEqualTo(TextRef.AndroidRes(CommonR.string.omnipod_common_fault_text))
    }
}
