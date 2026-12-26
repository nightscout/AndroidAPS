package app.aaps.pump.omnipod.common.ui

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus

/**
 * The text that the error of a failed activation step shows. When the pod reported a fault, the text tells the fault,
 * for example "Pod Fault: 020 ALARM_OCCLUDED". The text of the error itself is then a long technical message, and for
 * Omnipod 5 it holds the full alarm status response.
 *
 * @param fallback the text of the error itself, used when the pod did not report a fault
 */
fun activationErrorText(rh: TextResolver, alarmType: AlarmType?, podStatus: PodStatus?, fallback: () -> String): String =
    when {
        alarmType != null                              ->
            rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarmType.code, alarmType.toString())

        podStatus?.isActivationTimeExceeded() == true ->
            rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)

        // A fault whose alarm status was not read yet.
        podStatus == PodStatus.ALARM                   -> rh.gs(OmnipodCommonStrings.omnipod_common_fault_text)
        else                                           -> fallback()
    }
