package app.aaps.pump.tandem.common.comm.ui

import androidx.lifecycle.MutableLiveData
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.comm.data.CommunicationListener
import app.aaps.pump.tandem.common.comm.history.HistoryRetriever
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.response.HomeScreenMirrorDto
import app.aaps.pump.tandem.common.keys.TandemIntNonPreferenceKey

import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.models.StatusMessage
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpAlertSnoozeRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.DismissNotificationResponse
import com.jwoglom.pumpx2.pump.messages.response.control.EnterChangeCartridgeModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.EnterFillTubingModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ExitChangeCartridgeModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ExitFillTubingModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ResumePumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SuspendPumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.DetectingCartridgeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.EnterChangeCartridgeModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillTubingStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpAlertSnoozeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpSoundsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LoadStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import dev.zacsweers.metro.AppScope
import java.time.Instant
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class TandemUICommunication(
    var dataStore: TandemUIDataStore,
    var pumpStatus: TandemPumpStatus,
    var preferences: Preferences,
    var aapsLogger: AAPSLogger,
    var uiInteraction: UiInteraction,
    var notificationManager: NotificationManager
): CommunicationListener {

    var setPumpAlertSnoozeRequest : SetPumpAlertSnoozeRequest? = null

    companion object {
        var TAG = LTag.PUMPCOMM
    }

    var tandemPumpCommunicationManager : TandemPumpCommunicationManager? = null
        set(value) {
            aapsLogger.debug("tandemCommunicationManager set: $value")
            if (value==null) {
                if (field!=null) {
                    field!!.communicationListener = null
                }
            }
            field = value
            aapsLogger.debug("tandemCommunicationManager set: $field")
        }

    lateinit var historyRetriever: HistoryRetriever

    var messageCount = 0


    fun sendCommand(request: Message): Boolean {

        aapsLogger.debug(TAG, "Send command $request ")

        //aapsLogger.debug(TAG, "Send command ${this.tandemPumpCommunicationManager}")

        if (this.tandemPumpCommunicationManager==null) {
            aapsLogger.error(TAG, "Command ${request.javaClass.name} couldn't be executed because tandemCommunicationManager is null.")
            return false
        }

        // Always (re)bind: the listener from a previous download cycle (or a UI screen) may
        // still be attached, and stale instances drop history responses (receivedLogStatus etc.
        // never invoked). Rebinding is idempotent and guarantees the active instance routes
        // this download's responses into the shared HistoryRetriever.
        val previousListener = tandemPumpCommunicationManager!!.communicationListener
        tandemPumpCommunicationManager!!.communicationListener = this
        if (previousListener != null && previousListener !== this) {
            aapsLogger.info(TAG, "Rebound communicationListener: previous=${previousListener.javaClass.simpleName} -> new instance (previous listener was still attached)")
        }

        if (!tandemPumpCommunicationManager!!.isPumpFullyConnected()) {
            aapsLogger.warn(TAG, "Command ${request::class.simpleName} couldn't be executed because pump is not fully connected yet.")
            return false
        }

        if (request is SetPumpAlertSnoozeRequest) {
            if (setPumpAlertSnoozeRequest != null) {
                aapsLogger.warn(TAG, "Alert Snooze request already pending")
                return false
            }

            setPumpAlertSnoozeRequest = request
        }

        tandemPumpCommunicationManager!!.sendCommandWithListener(request)

        return true

    }


    override fun onReceiveMessage(message: Message) {

        messageCount++

        if (message is ApiVersionResponse) {
            aapsLogger.debug(TAG, "Got ApiVersionRequest: $message")
        } else if (message is TimeSinceResetResponse) {
            aapsLogger.debug(TAG,"Got TimeSinceResetResponse: $message")
        }

        aapsLogger.debug(TAG , "TUC: Message received: ${message.javaClass.name}")
        dataStore.pumpLastMessageTimestamp.value = Instant.now()
        dataStore.debugLastReceivedMessage.postValue(message)


        if (NotificationBundle.isNotificationResponse(message)) {
            // returns an instance of itself: ensures that watchers get the updated values
            if (dataStore.notificationBundle.value == null) {
                dataStore.notificationBundle.value = NotificationBundle()
            }

            dataStore.notificationBundle.value = dataStore.notificationBundle.value?.add(message)

            return
        }


        when (message) {

            is DismissNotificationResponse -> {
                aapsLogger.info(TAG, "DismissNotificationResponse received: success=${message.isStatusOK}")
            }
            is HomeScreenMirrorResponse -> {
                val runningState = if (message.basalStatusIcon == HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND) PumpRunningState.Suspended else PumpRunningState.Running
                dataStore.pumpRunningState.value = runningState
                pumpStatus.pumpRunningState = runningState

                // Ground truth of actual delivery state - command ACKs (e.g. ResumePumping)
                // can report success while the pump has not actually resumed.
                dataStore.mirrorBasalStatus.value = message.basalStatusIcon

                pumpStatus.pumpStatusMirror = HomeScreenMirrorDto()
                pumpStatus.pumpStatusMirror!!.parse(message.cargo)
            }
            is TempRateResponse -> {
                dataStore.tempRateActive.value = message.active
                dataStore.tempRateDetails.value = message
            }
            is TimeSinceResetResponse -> {
                dataStore.timeSinceResetResponse.value = message
            }
            is EnterChangeCartridgeModeStateStreamResponse -> {
                dataStore.enterChangeCartridgeState.value = message
            }
            is DetectingCartridgeStateStreamResponse -> {
                dataStore.detectingCartridgeState.value = message
            }
            is FillTubingStateStreamResponse -> {
                dataStore.fillTubingState.value = message
            }
            is ExitFillTubingModeStateStreamResponse -> {
                dataStore.exitFillTubingState.value = message
            }
            is FillCannulaStateStreamResponse -> {
                dataStore.fillCannulaState.value = message
            }
            is InsulinStatusResponse -> {
                dataStore.insulinStatus.value = message
            }
            is LoadStatusResponse -> {
                dataStore.loadStatus.value = message
                // Reconcile mode flags from the source of truth.
                val active = message.isLoadingActive
                val ls = message.loadState
                val inChange = active && ls == LoadStatusResponse.LoadState.CHANGE_CARTRIDGE
                val inTubing = active && ls == LoadStatusResponse.LoadState.PRIME_TUBING
                if (dataStore.inChangeCartridgeMode.value != inChange) dataStore.inChangeCartridgeMode.value = inChange
                if (dataStore.inFillTubingMode.value != inTubing) dataStore.inFillTubingMode.value = inTubing
            }
            // is PumpingStateStreamResponse -> {
            //     dataStore.pumpingState.value = message
            // }
            is EnterChangeCartridgeModeResponse -> {
                if (!message.isStatusOK) {
                    unsuccessfulAlert(message.messageName())
                    sendCommand(LoadStatusRequest())
                } else {
                    dataStore.inChangeCartridgeMode.value = true
                }
            }
            is ExitChangeCartridgeModeResponse -> {
                if (message.status != 0) {
                    unsuccessfulAlert(message.messageName())
                    sendCommand(LoadStatusRequest())
                } else {
                    dataStore.inChangeCartridgeMode.value = false
                }
            }
            is EnterFillTubingModeResponse -> {
                if (!message.isStatusOK) {
                    unsuccessfulAlert(message.messageName())
                    sendCommand(LoadStatusRequest())
                } else {
                    dataStore.inFillTubingMode.value = true
                }
            }
            is ExitFillTubingModeResponse -> {
                if (!message.isStatusOK) {
                    unsuccessfulAlert(message.messageName())
                    sendCommand(LoadStatusRequest())
                } else {
                    dataStore.inFillTubingMode.value = false
                }
            }
            is SetTempRateResponse -> {
                if (!message.isStatusOK)
                    unsuccessfulAlert(message.messageName())
                else {
                    aapsLogger.debug("Set Temp Rate Sent: ${message.tempRateId}")
                    sendCommand(TempRateRequest()) // for refreshing the screen
                }
            }
            is PumpGlobalsResponse      -> {
                aapsLogger.info(
                    TAG,
                    "PumpGlobals sounds: " +
                        "button=${message.buttonAnnun}, " +
                        "quickBolus=${message.quickBolusAnnun}, " +
                        "bolus=${message.bolusAnnun}, " +
                        "reminder=${message.reminderAnnun}, " +
                        "alert=${message.alertAnnun}, " +
                        "alarm=${message.alarmAnnun}, " +
                        "fillTubing=${message.fillTubingAnnun}"
                )
                dataStore.pumpGlobalResponse.value = message
            }
            is SetPumpSoundsResponse      -> {
                dataStore.setPumpSoundsResponse.value = message

                if (!message.isStatusOK) {
                    unsuccessfulAlert(message.messageName())
                } else {
                    aapsLogger.debug(TAG, "Set Pump Sounds successful")
                    sendCommand(PumpGlobalsRequest())
                }
            }
            is SetPumpAlertSnoozeResponse -> {
                val request = this.setPumpAlertSnoozeRequest
                this.setPumpAlertSnoozeRequest = null

                if (!message.isStatusOK) {
                    unsuccessfulAlert(message.messageName())
                } else if (request != null) {
                    aapsLogger.debug(TAG, "Set Pump Alert Snooze successful")

                    val value = if (request.snoozeEnabled) {
                        request.snoozeDurationMins
                    } else {
                        0
                    }

                    preferences.put(
                        TandemIntNonPreferenceKey.AlertSnooze,
                        value
                    )
                } else {
                    aapsLogger.warn(
                        TAG,
                        "SetPumpAlertSnoozeResponse received without pending request"
                    )
                }

                dataStore.setPumpAlertSnoozeResponse.value = message
            }
            is HistoryLogStatusResponse   -> {
                dataStore.historyLogStatus.value = message

                if (::historyRetriever.isInitialized) {
                    historyRetriever.receivedStatus(message)
                } else {
                    aapsLogger.error(TAG, "HistoryLogStatusResponse dropped: historyRetriever not initialized on this TandemUICommunication instance")
                }
            }
            is HistoryLogResponse -> {
                if (::historyRetriever.isInitialized) {
                    historyRetriever.receivedLogResponse(message)
                } else {
                    aapsLogger.error(TAG, "HistoryLogResponse dropped: historyRetriever not initialized on this TandemUICommunication instance")
                }
            }
            is HistoryLogStreamResponse -> {
                if (::historyRetriever.isInitialized) {
                    historyRetriever.receivedLogStreamResponse(message)
                } else {
                    aapsLogger.error(TAG, "HistoryLogStreamResponse dropped: historyRetriever not initialized on this TandemUICommunication instance")
                }
            }
            is ResumePumpingResponse    -> {
                aapsLogger.info(TAG, "ResumePumpingResponse received with status=${message.isStatusOK}")
                dataStore.resumePumpingResult.postValue(ResumePumpingResult(message.isStatusOK, message.status))
                if (message.isStatusOK) {
                    //dataStore.basalStatus.value = BasalStatus.ON
                    dataStore.pumpRunningState.value = PumpRunningState.Running
                    pumpStatus.pumpRunningState = PumpRunningState.Running
                } else {
                    unsuccessfulAlert(message.messageName())
                }
            }
            is SuspendPumpingResponse   -> {
                aapsLogger.info(TAG, "SuspendPumpingResponse received with status=${message.isStatusOK}")
                if (message.isStatusOK) {
                    dataStore.pumpRunningState.value = PumpRunningState.Suspended
                    pumpStatus.pumpRunningState = PumpRunningState.Suspended
                } else {
                    unsuccessfulAlert(message.messageName())
                }
            }

            is StopTempRateResponse -> {
                if (message.isStatusOK) {
                    dataStore.stopTempRateResponse.value = message
                } else {
                    unsuccessfulAlert(message.messageName())
                }
            }

            is StatusMessage        -> {
                aapsLogger.error(TAG, "Received StatusMessage which is not yet supported: ${message.javaClass.name}, success=${message.isStatusOK}")
                if (!message.isStatusOK) unsuccessfulAlert(message.messageName())
            }
            else -> {
                aapsLogger.error(TAG, "Command processing for ${message.javaClass.name} not yet supported.")
            }
        }

    }

    private fun unsuccessfulAlert(req: String) {

        aapsLogger.error(TAG,"$req was not successful. The pump returned an error fulfilling the request." )


        notificationManager.post(
            id = NotificationId.TANDEM_PUMP_MESSAGE_ERROR,
            text = "$req was not successful. The pump returned an error fulfilling the request.",
            level = NotificationLevel.URGENT,
            sound = AlarmSound.URGENT_ALARM
        )

//        val show = AlertDialog.Builder(context)
//            .setTitle("Failed Pump Request")
//            .setMessage("$req was not successful. The pump returned an error fulfilling the request.")
//            .setPositiveButton("OK", null)
//            .show()
    }



//    }


}
