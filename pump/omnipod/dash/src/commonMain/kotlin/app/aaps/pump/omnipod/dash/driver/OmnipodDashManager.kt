package app.aaps.pump.omnipod.dash.driver

import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import kotlinx.coroutines.flow.Flow

interface OmnipodDashManager {

    /**
     * True from the moment [activatePodPart1] or [activatePodPart2] is collected until it completes,
     * fails or is cancelled. The activation talks to the pod outside the command queue, so the queue
     * must not use or close the BLE link during this time.
     */
    val isActivationRunning: Boolean

    fun activatePodPart1(lowReservoirAlertTrigger: AlertTrigger.ReservoirVolumeTrigger?): Flow<PodEvent>

    fun activatePodPart2(basalProgram: BasalProgram, userConfiguredExpirationReminderHours: Long?, userConfiguredExpirationAlarmHours: Long?): Flow<PodEvent>

    fun getStatus(type: ResponseType.StatusResponseType): Flow<PodEvent>

    fun setBasalProgram(basalProgram: BasalProgram, hasBasalBeepEnabled: Boolean): Flow<PodEvent>

    fun suspendDelivery(hasBasalBeepEnabled: Boolean): Flow<PodEvent>

    fun setTempBasal(rate: Double, durationInMinutes: Short, tempBasalBeeps: Boolean): Flow<PodEvent>

    fun stopTempBasal(hasTempBasalBeepEnabled: Boolean): Flow<PodEvent>

    fun bolus(units: Double, confirmationBeeps: Boolean, completionBeeps: Boolean): Flow<PodEvent>

    fun stopBolus(beep: Boolean): Flow<PodEvent>

    fun playBeep(beepType: BeepType): Flow<PodEvent>

    fun programAlerts(alertConfigurations: List<AlertConfiguration>): Flow<PodEvent>

    fun silenceAlerts(alertTypes: Set<AlertType>): Flow<PodEvent>

    fun deactivatePod(): Flow<PodEvent>

    fun disconnect(closeGatt: Boolean = false)

    /** Closes the link and forgets it, so the next connect starts new. For a driver that stops. */
    fun closeLink()

    /**
     * Removes the bond the phone has with the pod, if it has one. For a pod that is removed from AAPS. It needs the
     * address of the pod, so it is called before the pod state is cleared.
     */
    fun removeBond()

    fun connect(stop: StopConnecting): Flow<PodEvent>
}
