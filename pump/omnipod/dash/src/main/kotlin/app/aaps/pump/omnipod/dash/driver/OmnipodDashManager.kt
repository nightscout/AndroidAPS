package app.aaps.pump.omnipod.dash.driver

import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import io.reactivex.rxjava3.core.Observable

interface OmnipodDashManager {

    /**
     * True from the moment [activatePodPart1] or [activatePodPart2] is subscribed until it completes,
     * fails or is disposed. The activation talks to the pod outside the command queue, so the queue
     * must not use or close the BLE link during this time.
     */
    val isActivationRunning: Boolean

    fun activatePodPart1(lowReservoirAlertTrigger: AlertTrigger.ReservoirVolumeTrigger?): Observable<PodEvent>

    fun activatePodPart2(basalProgram: BasalProgram, userConfiguredExpirationReminderHours: Long?, userConfiguredExpirationAlarmHours: Long?): Observable<PodEvent>

    fun getStatus(type: ResponseType.StatusResponseType): Observable<PodEvent>

    fun setBasalProgram(basalProgram: BasalProgram, hasBasalBeepEnabled: Boolean): Observable<PodEvent>

    fun suspendDelivery(hasBasalBeepEnabled: Boolean): Observable<PodEvent>

    fun setTempBasal(rate: Double, durationInMinutes: Short, tempBasalBeeps: Boolean): Observable<PodEvent>

    fun stopTempBasal(hasTempBasalBeepEnabled: Boolean): Observable<PodEvent>

    fun bolus(units: Double, confirmationBeeps: Boolean, completionBeeps: Boolean): Observable<PodEvent>

    fun stopBolus(beep: Boolean): Observable<PodEvent>

    fun playBeep(beepType: BeepType): Observable<PodEvent>

    fun programAlerts(alertConfigurations: List<AlertConfiguration>): Observable<PodEvent>

    fun silenceAlerts(alertTypes: Set<AlertType>): Observable<PodEvent>

    fun deactivatePod(): Observable<PodEvent>

    fun disconnect(closeGatt: Boolean = false)

    /** Closes the link and forgets it, so the next connect starts new. For a driver that stops. */
    fun closeLink()

    /**
     * Removes the bond the phone has with the pod, if it has one. For a pod that is removed from AAPS. It needs the
     * address of the pod, so it is called before the pod state is cleared.
     */
    fun removeBond()

    fun connect(stop: StopConnecting): Observable<PodEvent>
}
