package app.aaps.pump.omnipod.common.ui

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The error of a failed activation step showed the text of the exception. For Omnipod 5 that was the full alarm status
 * response, twice. A pod that reported a fault now shows the fault.
 */
class ActivationErrorTextTest {

    private val rh: TextResolver = mock()

    @Test
    fun `a pod with an alarm shows its fault`() {
        whenever(rh.gs(eq(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description), eq(20), eq("ALARM_OCCLUDED")))
            .thenReturn("Pod Fault: 020 ALARM_OCCLUDED")

        val text = activationErrorText(rh, AlarmType.ALARM_OCCLUDED, PodStatus.ALARM) { "long technical text" }

        assertThat(text).isEqualTo("Pod Fault: 020 ALARM_OCCLUDED")
    }

    @Test
    fun `a pod with LUMP_OF_COAL says that its activation time is exceeded`() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)).thenReturn("Activation time exceeded")

        val text = activationErrorText(rh, null, PodStatus.LUMP_OF_COAL) { "long technical text" }

        assertThat(text).isEqualTo("Activation time exceeded")
    }

    // An alarm status response with fault code 0 gives NONE, and the drivers store it. It is not a fault.
    @Test
    fun `a pod with LUMP_OF_COAL and the fault code NONE says that its activation time is exceeded`() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)).thenReturn("Activation time exceeded")

        val text = activationErrorText(rh, AlarmType.NONE, PodStatus.LUMP_OF_COAL) { "long technical text" }

        assertThat(text).isEqualTo("Activation time exceeded")
    }

    @Test
    fun `a pod in alarm whose alarm status is not read yet says that delivery stopped`() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_fault_text)).thenReturn("Insulin delivery stopped.")

        val text = activationErrorText(rh, null, PodStatus.ALARM) { "long technical text" }

        assertThat(text).isEqualTo("Insulin delivery stopped.")
    }

    // The Errors row of the pod page uses this: no text means no error to show
    @Test
    fun `a healthy pod has no fault text, also with the fault code NONE`() {
        assertThat(podFaultTextOrNull(rh, null, PodStatus.CLUTCH_DRIVE_ENGAGED)).isNull()
        assertThat(podFaultTextOrNull(rh, AlarmType.NONE, PodStatus.RUNNING_ABOVE_MIN_VOLUME)).isNull()
    }

    @Test
    fun `a pod with no fault shows the error itself`() {
        val text = activationErrorText(rh, null, PodStatus.CLUTCH_DRIVE_ENGAGED) { "Could not connect" }

        assertThat(text).isEqualTo("Could not connect")
    }
}
