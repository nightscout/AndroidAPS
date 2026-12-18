package app.aaps.pump.omnipod.omnipod5.ui.compose

import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

internal class PodFaultTextTest {

    private val titles = mapOf(
        PdmFaultCategory.RESERVOIR_EMPTY to Omnipod5Strings.omnipod_o5_fault_title_reservoir_empty,
        PdmFaultCategory.AUTO_OFF to Omnipod5Strings.omnipod_o5_fault_title_auto_off,
        PdmFaultCategory.POD_EXPIRED to Omnipod5Strings.omnipod_o5_fault_title_pod_expired,
        PdmFaultCategory.OCCLUDED to Omnipod5Strings.omnipod_o5_fault_title_occluded,
        PdmFaultCategory.POD_ERROR to Omnipod5Strings.omnipod_o5_fault_title_pod_error
    )

    @Test
    fun eachFaultCategoryHasItsOwnTitle() {
        titles.forEach { (category, title) ->
            assertThat(O5PodFaultTexts.title(category)).isEqualTo(title)
        }
    }

    /**
     * As in the Omnipod 5 app: only "Pod Expired" and "Pod Error" show the Ref code. The other faults have the same
     * text without it: no "Pod empty" line, the title says it already, and no "Check your BG" for an occlusion, AAPS
     * reads the CGM all the time.
     */
    @Test
    fun onlyAnExpiredPodAndAPodErrorShowTheRef() {
        PdmFaultCategory.entries.forEach { category ->
            val withRef = category == PdmFaultCategory.POD_EXPIRED || category == PdmFaultCategory.POD_ERROR
            val expected =
                if (withRef) OmnipodCommonStrings.omnipod_common_fault_text_ref.withArgs("ref")
                else OmnipodCommonStrings.omnipod_common_fault_text
            assertThat(O5PodFaultTexts.text(category, "ref")).isEqualTo(expected)
        }
    }

    @Test
    fun aFaultWithoutARefHasTheTextWithoutIt() {
        assertThat(O5PodFaultTexts.text(PdmFaultCategory.POD_ERROR, null)).isEqualTo(OmnipodCommonStrings.omnipod_common_fault_text)
    }
}
