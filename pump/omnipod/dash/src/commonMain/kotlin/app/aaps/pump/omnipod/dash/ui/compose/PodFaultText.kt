package app.aaps.pump.omnipod.dash.ui.compose

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.alerts.PodFaultTexts
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.dash.OmnipodDashStrings

/**
 * A pod fault in the words of the Dash PDM, for the pump alert and the overview. Two changes: the PDM's "Auto-Off"
 * text says the PDM and the pod did not talk for 4 hours. AAPS never sets any pod alert to auto-off, so that is not
 * the cause under AAPS, and the title keeps only the PDM's name for the fault. And an occlusion has the same text as
 * the other faults, without the PDM's "Check your BG": AAPS reads the CGM all the time.
 */
object DashPodFaultTexts : PodFaultTexts {

    override fun title(category: PdmFaultCategory): TextRef =
        when (category) {
            PdmFaultCategory.RESERVOIR_EMPTY -> OmnipodDashStrings.omnipod_dash_fault_title_reservoir_empty
            PdmFaultCategory.AUTO_OFF        -> OmnipodDashStrings.omnipod_dash_fault_title_auto_off
            PdmFaultCategory.POD_EXPIRED     -> OmnipodDashStrings.omnipod_dash_fault_title_pod_expired
            PdmFaultCategory.OCCLUDED        -> OmnipodDashStrings.omnipod_dash_fault_title_occluded
            PdmFaultCategory.POD_ERROR       -> OmnipodDashStrings.omnipod_dash_fault_title_pod_error
        }

    override fun text(category: PdmFaultCategory, ref: String?): TextRef =
        if (ref == null) OmnipodCommonStrings.omnipod_common_fault_text
        else OmnipodCommonStrings.omnipod_common_fault_text_ref.withArgs(ref)
}

/** The fault the way the Dash PDM shows it: heading, what to do and the Ref code, so it can be reported to Insulet. */
fun PdmFaultCategory.notificationText(rh: TextResolver, ref: String): String =
    rh.gs(
        OmnipodCommonStrings.omnipod_common_pdm_notification_format,
        rh.gs(DashPodFaultTexts.title(this)),
        rh.gs(DashPodFaultTexts.text(this, ref))
    )
