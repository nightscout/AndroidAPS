package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory

/**
 * How a driver names a pod fault: in the words of the user's own device (the Dash PDM, the Omnipod 5 app), so the
 * alert says what the user knows from it and what Insulet support asks about. The two devices use different words, so
 * each driver has its own. The alert settings show the neutral title of the kind ([OmnipodAlertKind.title]).
 */
interface PodFaultTexts {

    /** The heading of the fault, as the device shows it. */
    fun title(category: PdmFaultCategory): TextRef

    /** What happened and what to do, with the PDM reference ("Ref: ...") for a support call when there is one. */
    fun text(category: PdmFaultCategory, ref: String?): TextRef
}
