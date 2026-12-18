package app.aaps.pump.omnipod.omnipod5.ui.compose

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.alerts.PodFaultTexts
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings

/**
 * A pod fault in the words of the Omnipod 5 app, for the pump alert and the overview. Like the app, only "Pod Expired"
 * and "Pod Error" show the Ref code. Two changes: the app's "Pod Shut-Off" text says the app and the pod did not
 * talk for 4 hours. AAPS never sets any pod alert to auto-off, so that is not the cause under AAPS, and the title
 * keeps only the app's name for the fault. And an occlusion has the same text as the other faults, without the app's
 * "Check your BG": AAPS reads the CGM all the time. An empty reservoir also has the same text: the app's "Pod empty: no
 * insulin left in Pod." says only what the title says already.
 */
object O5PodFaultTexts : PodFaultTexts {

    override fun title(category: PdmFaultCategory): TextRef = when (category) {
        PdmFaultCategory.RESERVOIR_EMPTY -> Omnipod5Strings.omnipod_o5_fault_title_reservoir_empty
        PdmFaultCategory.AUTO_OFF        -> Omnipod5Strings.omnipod_o5_fault_title_auto_off
        PdmFaultCategory.POD_EXPIRED     -> Omnipod5Strings.omnipod_o5_fault_title_pod_expired
        PdmFaultCategory.OCCLUDED        -> Omnipod5Strings.omnipod_o5_fault_title_occluded
        PdmFaultCategory.POD_ERROR       -> Omnipod5Strings.omnipod_o5_fault_title_pod_error
    }

    override fun text(category: PdmFaultCategory, ref: String?): TextRef = when (category) {
        PdmFaultCategory.RESERVOIR_EMPTY,
        PdmFaultCategory.OCCLUDED,
        PdmFaultCategory.AUTO_OFF        -> OmnipodCommonStrings.omnipod_common_fault_text

        PdmFaultCategory.POD_EXPIRED,
        PdmFaultCategory.POD_ERROR       ->
            if (ref == null) OmnipodCommonStrings.omnipod_common_fault_text
            else OmnipodCommonStrings.omnipod_common_fault_text_ref.withArgs(ref)
    }
}

/** The fault the way the Omnipod 5 app shows it: heading, what to do and, for some faults, the Ref code. */
fun PdmFaultCategory.notificationText(rh: TextResolver, ref: String): String =
    rh.gs(
        OmnipodCommonStrings.omnipod_common_pdm_notification_format,
        rh.gs(O5PodFaultTexts.title(this)),
        rh.gs(O5PodFaultTexts.text(this, ref))
    )
