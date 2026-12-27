package app.aaps.pump.omnipod.common.ui

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault

/**
 * The text that tells the user why the pod stopped for good, or null when the pod reported nothing of that kind:
 * - a fault with a code: the fault, for example "Pod Fault: 020 ALARM_OCCLUDED"
 * - LUMP_OF_COAL: the activation took too long
 * - ALARM with no fault code read yet: insulin delivery stopped
 *
 * The fault code NONE is not a fault. A real Dash pod with LUMP_OF_COAL stored it (seen in a log of 2026-12-26), and the
 * text was then "Pod Fault: 000 NONE".
 */
fun podFaultTextOrNull(rh: TextResolver, alarmType: AlarmType?, podStatus: PodStatus?): String? =
    when {
        alarmType != null && alarmType.isFault()      ->
            rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarmType.code, alarmType.toString())

        podStatus?.isActivationTimeExceeded() == true ->
            rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)

        podStatus == PodStatus.ALARM                  -> rh.gs(OmnipodCommonStrings.omnipod_common_fault_text)
        else                                          -> null
    }

/**
 * The text that the error of a failed activation step shows: what [podFaultTextOrNull] tells, when the pod stopped for
 * good. The text of the error itself is then a long technical message, and for Omnipod 5 it holds the full alarm status
 * response.
 *
 * @param fallback the text of the error itself, used when the pod did not report a fault
 */
fun activationErrorText(rh: TextResolver, alarmType: AlarmType?, podStatus: PodStatus?, fallback: () -> String): String =
    podFaultTextOrNull(rh, alarmType, podStatus) ?: fallback()
