package app.aaps.pump.tandem.common.comm

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.data.PumpTimeDifferenceDto
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.tandem.common.defs.PumpErrorType
import app.aaps.pump.tandem.common.util.fromEpochMilliseconds
import app.aaps.pump.tandem.common.util.now
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.data.CommunicationListener
import app.aaps.pump.tandem.common.comm.link.TandemLink
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.common.comm.link.TandemLinkListener
import app.aaps.pump.tandem.common.comm.ui.TandemUiStateWriter
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.tandemDataStore
import app.aaps.pump.tandem.common.events.EventHandleQualifyingEvent
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import kotlinx.datetime.LocalDateTime
import org.joda.time.DateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * This is low-level driver that does all communication with pump, with an exception to pairing.
 *
 * It talks to the pump through a [TandemLink] made by [linkFactory] for the pump with Bluetooth address [address]: the
 * real one is pumpX2 over Bluetooth. This class has the logic (connect loop, handshake, waiting for answers) and does
 * not know which link it has.
 */
class TandemPumpCommunicationManager(
    var resourceHelper: ResourceHelper,
    var aapsLogger: AAPSLogger,
    var rxBus: RxBus,
    var preferences: Preferences,
    var pumpUtil: TandemPumpUtil,
    var pumpStatus: TandemPumpStatus,
    private val address: String,
    private val linkFactory: TandemLinkFactory
) : TandemLinkListener {

    @Volatile var connected = false
    @Volatile var errorConnecting = false

    // True while the *host* (command queue / user) has intentionally disconnected, e.g. the
    // idle-disconnect after waitForDisconnectionInSeconds(). Used to veto pumpX2's internal
    // auto-reconnect for planned teardowns: resurrecting the link creates a zombie connection
    // that occupies the pump's single connection slot and blocks the next real connectToPump().
    @Volatile var plannedDisconnect = false
    val commandRequestModeRunning: Boolean
        get() { return inFlightRequests.isNotEmpty() }

    var dataStore: TandemUiStateWriter = tandemDataStore

    var communicationListener : CommunicationListener? = null
        set(value) {
            // NOTE: `field = value` must run UNCONDITIONALLY. It previously sat inside the else
            // branch, so passing null switched operationMode back to StandardOperation but left
            // the stale listener attached - responses then routed to a dead listener instance
            // (observed 2026-08-31 22:56: a HistoryLogStatusResponse was silently dropped and the
            // history download wedged the CommandExecutor for its full timeout).
            operationMode = if (value==null) OperationMode.StandardOperation
                           else OperationMode.ExternalListenerOperation
            field = value
        }

    private var handshakingStartTime: Long = 0L

    @Volatile private var link: TandemLink? = null

    val inFlightRequests: MutableSet<Message> = ConcurrentHashMap.newKeySet()
    val inFlightResponses: MutableSet<Message> = ConcurrentHashMap.newKeySet()

    var apiVersionResponseReceived = false
    lateinit var apiVersionResponse: ApiVersionResponse

    @Volatile var operationMode: OperationMode = OperationMode.None

    companion object {
        val TAG = LTag.PUMPBTCOMM
        const val COMMAND_TIMEOUT = 5 * 1000  // 5s (in ms) timeout for receiving pump command response
        const val HANDSHAKE_TIMEOUT = 30 * 1000L  // 30s (in ms) timeout for handshake (pairing) connecting flow
        const val CONNECT_TIMEOUT = 60 * 1000L // 60s (in ms) timeout for complete connecting flow
        const val CONNECT_TOTAL_TIMEOUT = 180 * 1000L // 180s (in ms) hard cap for the whole connect call
    }


    fun connect(): Boolean {

        aapsLogger.info(TAG, "connect() ")

        val link = this.link ?: linkFactory.create(address, this).also { this.link = it }

        connected = false
        val wasPlannedDisconnect = plannedDisconnect
        plannedDisconnect = false
        aapsLogger.info(
            TAG,
            "connect(): plannedDisconnect $wasPlannedDisconnect -> false, preventReconnect=${pumpUtil.preventReconnect}, " +
                "preventQueueExecution=${pumpStatus.preventQueueExecution}"
        )
        val connectStartTime = System.currentTimeMillis()
        operationMode = OperationMode.ConnectionMode
        link.start()

        while (operationMode == OperationMode.ConnectionMode) {

            Thread.sleep(500)

            if (connected) {
                // The handshake has ended the connection mode, and the queue may run a command since then. A history read
                // has a mode of its own. To set the mode here would send its answer to the wrong place.
                aapsLogger.info(TAG, "connected: true, mode: $operationMode")
                break
            } else if (errorConnecting) {
                aapsLogger.info(TAG, "connected: false error: true")
                operationMode = OperationMode.StandardOperation
            } else if (handshakingStartTime > 0 &&
                       pumpUtil.driverStatus == PumpDriverState.Handshaking &&
                       System.currentTimeMillis() - handshakingStartTime > HANDSHAKE_TIMEOUT) {
                aapsLogger.error(TAG, "Handshake timeout after ${HANDSHAKE_TIMEOUT / 1000}s, forcing disconnect")
                handshakingStartTime = 0L
                errorConnecting = true
                forceDisconnect(onDisconnect = false, tandemError = null)
            } else if (handshakingStartTime > 0 &&
                    pumpUtil.driverStatus == PumpDriverState.Connecting &&
                    System.currentTimeMillis() - connectStartTime > CONNECT_TIMEOUT) {
                aapsLogger.error(TAG, "Connection timeout after ${CONNECT_TIMEOUT / 1000}s, forcing disconnect")
                errorConnecting = true
                forceDisconnect(onDisconnect = false, tandemError = null)
            } else if (System.currentTimeMillis() - connectStartTime > CONNECT_TOTAL_TIMEOUT) {
                // Hard cap independent of handshakingStartTime: when the link drops BEFORE
                // service discovery completes, handshakingStartTime stays 0 and neither of
                // the timeouts above can fire - this loop then blocked forever holding
                // inConnectMode=true, silently swallowing every future connect attempt.
                aapsLogger.error(TAG, "Connect total deadline (${CONNECT_TOTAL_TIMEOUT / 1000}s) exceeded - aborting connect")
                handshakingStartTime = 0L
                errorConnecting = true
                forceDisconnect(onDisconnect = false, tandemError = null)
            }
        }


        // Conservative until the first status read resolves running-state: set Unknown before
        // flipping connected true so the availability gate never sees a stale (connected, Running).
        pumpStatus.pumpConnectedFlow.value = connected
        tandemDataStore.postPumpConnected(connected)


        return connected
    }

    /** Publishes the disconnected delivery state: running-state Unknown + not connected. */
    private fun publishDisconnectedState() {
        pumpStatus.pumpConnectedFlow.value = false
        tandemDataStore.postPumpConnected(false)
    }


    fun disconnect(): Boolean {

        aapsLogger.info(TAG, "disconnect()")

        // Mark as host-initiated BEFORE tearing down, so the pumpX2 disconnect callback knows
        // not to auto-reconnect (see onPumpDisconnected).
        plannedDisconnect = true
        aapsLogger.info(TAG, "disconnect(): plannedDisconnect=true (preventReconnect=${pumpUtil.preventReconnect} before teardown)")

        // Fully tear down the link, so the next connect() builds a fresh one.
        closeLink()

        connected = false
        operationMode = OperationMode.None

        publishDisconnectedState()

        aapsLogger.info(
            TAG,
            "disconnect(): teardown complete, connected=$connected, preventReconnect=${pumpUtil.preventReconnect}, " +
                "plannedDisconnect=$plannedDisconnect"
        )
        return connected
    }


    /**
     * Ends the link for good. Ending it means "do not connect again by yourself", so the preventReconnect latch is set
     * here, for every kind of link. The handshake clears it again.
     */
    private fun closeLink() {
        val wasPreventReconnect = pumpUtil.preventReconnect
        pumpUtil.preventReconnect = true
        aapsLogger.info(TAG, "closeLink: preventReconnect $wasPreventReconnect -> true (link=${link != null})")
        link?.close()
        link = null
    }


    override fun onInitialConnection() {
        aapsLogger.info(TAG, "onInitialConnection")

        connected = false
        errorConnecting = false
        operationMode = OperationMode.ConnectionMode
        handshakingStartTime = System.currentTimeMillis()
        pumpUtil.driverStatus = PumpDriverState.Handshaking
    }


    override fun onConnected() {
        aapsLogger.info(TAG, "onConnected")
    }


    /**
     * Sends command to the pump
     */
    @Synchronized
    fun sendCommand(request: Message): Message? {

        aapsLogger.info(TAG, "sendCommand: ${request.javaClass.simpleName}")

        operationMode = OperationMode.StandardOperation

        if (!initializePump(request)) {
            return null
        }

        if (!isPumpStillConnected()) {
            aapsLogger.error(TAG, "It seems Pump is no longer connected.")
            if (!tryToReconnectToPump()) {
                aapsLogger.error(TAG, "Couldn't re-connect to the Pump.")
                this.operationMode = OperationMode.None
                return null
            }
        }

        val link = this.link
        if (link == null) {
            aapsLogger.error(TAG, "No link to the pump, ${request.javaClass.simpleName} is not sent.")
            return null
        }

        this.inFlightRequests.add(request)
        link.send(request)
        aapsLogger.info(LTag.PUMPCOMM, "Sending Request: [code=${request.opCode()},class=${request::class.simpleName}]")

        val timeoutTime = System.currentTimeMillis() + COMMAND_TIMEOUT

        while (commandRequestModeRunning) {

            val commandResponse = this.inFlightResponses.find { it.opCode() == request.responseOpCode }
            if (commandResponse != null) {
                this.inFlightRequests.remove(request)
                this.inFlightResponses.remove(commandResponse)
                return commandResponse
            }

            pumpUtil.sleep(100)

            if (System.currentTimeMillis()>=timeoutTime) {
                aapsLogger.error(TAG, "Timeout for command ${request.javaClass.name} returning with null.")
                break
            }
        }

        this.inFlightRequests.remove(request)
        return null
    }


    private fun isPumpStillConnected(): Boolean {
        val bleConnected = link?.isLinkUp() == true
        if (!bleConnected && connected) {
            aapsLogger.warn(TAG, "BLE no longer connected; updating state.")
            connected = false
            pumpUtil.driverStatus = PumpDriverState.Disconnected
            publishDisconnectedState()
        }
        return bleConnected && connected
    }


    private fun tryToReconnectToPump(): Boolean {
        aapsLogger.warn(TAG, "Attempting to reconnect to pump.")

        pumpUtil.driverStatus = PumpDriverState.Connecting
        publishDisconnectedState()

        errorConnecting = false
        connected = false

        closeLink()
        operationMode = OperationMode.None

        val reconnectResult = connect()
        if (!reconnectResult) {
            aapsLogger.error(TAG, "Reconnect attempt failed.")
            pumpUtil.driverStatus = PumpDriverState.Disconnected
            publishDisconnectedState()
        }

        return reconnectResult
    }


    private fun initializePump(request: Message): Boolean {
        if (link?.awaitReady() != true) {
            aapsLogger.warn(LTag.PUMPCOMM, "Failed sendCommand, link not ready for ${request.opCode()} - ${request.javaClass.name}")
            return false
        }
        return true
    }


    fun sendCommandWithListener(request: Message): Boolean {

        operationMode = OperationMode.ExternalListenerOperation

        aapsLogger.info(LTag.PUMPCOMM, "sendCommandWithListener sendCommand with [request_code=${request.opCode()},request_class=${request.javaClass.simpleName},connected=$connected]")

        if (!initializePump(request)) {
            return false
        }

        aapsLogger.debug(LTag.PUMPCOMM, "Sending Request: [code=${request.opCode()},class=${request::class.simpleName}]")

        val link = this.link ?: return false
        link.send(request)

        return true
    }


    override fun onMessage(message: Message) {
        aapsLogger.info(LTag.PUMPBTCOMM, "Received Response: ${message.opCode()} - ${message.javaClass.simpleName} - Mode: $operationMode")

        when(operationMode) {
            OperationMode.ConnectionMode            -> receiveMessageInConnectMode(message)
            OperationMode.StandardOperation         -> receiveMessageInStandardMode(message)
            OperationMode.ExternalListenerOperation -> communicationListener!!.onReceiveMessage(message)
            else -> {
                aapsLogger.error("We are in None operation mode and we received Pump Message.")
            }
        }
    }


    fun receiveMessageInConnectMode(message: Message) {

        if (message is ApiVersionResponse) {

            apiVersionResponse = message

            val apiVersion = TandemPumpApiVersion.getApiVersionFromResponse(apiVersionResponse)

            aapsLogger.info(LTag.PUMPCOMM, "Api Version: ${apiVersionResponse.majorVersion}.${apiVersionResponse.minorVersion} : ${apiVersion.name} ")

            pumpStatus.tandemPumpFirmware = apiVersion
            pumpStatus.apiVersionResponse = message

            //sp.putString(TandemPumpConst.Prefs.PumpApiVersion, apiVersion.name)
            preferences.put(TandemStringPreferenceKey.PumpApiVersion, apiVersion.name)

            dataStore.postApiVersionResponse(message)

        } else if (message is TimeSinceResetResponse) {

            val timeSince : TimeSinceResetResponse = message

            aapsLogger.info(LTag.PUMPCOMM, "TimeSinceResetResponse: $message")

            val dtPump = LocalDateTime.fromEpochMilliseconds(timeSince.currentTimeInstant.toEpochMilli())

            val pumpTimeDifference = PumpTimeDifferenceDto(LocalDateTime.now(), dtPump)
            pumpStatus.pumpTime = pumpTimeDifference

            pumpUtil.driverStatus = PumpDriverState.Connected

            this.connected = true
            this.operationMode = OperationMode.StandardOperation

            // This handler runs on EVERY (re)connect, including pumpx2's internal auto-reconnect
            // after an RF drop — a path that bypasses connect(). Publish the connection fact here
            // so pumpConnectedFlow can never go stale-false while the link is demonstrably up.
            // (Stale false made PumpAvailabilitySync hold Unknown and fast-fail all delivery ops.)
            pumpStatus.pumpConnectedFlow.value = true
            dataStore.postPumpConnected(true)
            val preventReconnectBefore = pumpUtil.preventReconnect
            aapsLogger.info(
                TAG,
                "Handshake complete: pumpConnectedFlow=true [preventReconnect=$preventReconnectBefore, " +
                    "preventQueueExecution=${pumpStatus.preventQueueExecution}, errorType=${pumpUtil.errorType}]"
            )
            // tryToReconnectToPump() tears the link down through forceResetBluetoothHandler(), which
            // sets preventReconnect=true. Once the handshake succeeds the link is demonstrably back,
            // so that "do not reconnect" latch must not outlive it - otherwise isBusy() and
            // isInPreventConnectMode() stay true while connected, the queue logs "busy" forever and
            // the scheduled status refresh is suppressed (observed 2026-10-26 16:43:50).
            if (preventReconnectBefore) {
                pumpUtil.preventReconnect = false
                aapsLogger.info(TAG, "Handshake complete: cleared preventReconnect latch (link is up again)")
            }

            // A successful (re)handshake also invalidates any error state recorded against the
            // previous link, so a latched error cannot outlive the connection it described.
            if (pumpUtil.errorType != null || pumpUtil.errorDetails.isNotEmpty()) {
                val latchedType = pumpUtil.errorType
                val clearedDetails = pumpUtil.errorDetails
                pumpUtil.clearErrorDetails()
                aapsLogger.info(
                    TAG,
                    "Cleared error details after successful reconnect (core errorType latch left as-is: $latchedType) details='${clearedDetails.take(100)}'"
                )
            }

        } else if (message is PumpVersionResponse) {
            dataStore.postPumpVersionResponse(message)
        }
    }


    fun receiveMessageInStandardMode(message: Message) {
        if (!this.commandRequestModeRunning) {
            aapsLogger.warn(LTag.PUMPCOMM, "No Command Requested, but received message [code=${message.opCode()},class=${message::class.simpleName}]")
        } else {
            val matchingRequest = inFlightRequests.find { it.responseOpCode == message.opCode() }
            if (matchingRequest != null) {
                aapsLogger.info(LTag.PUMPCOMM, "Response received [code=${message.opCode()},class=${message::class.simpleName}]")
                this.inFlightResponses.add(message)
            } else {
                if (message is ApiVersionResponse) {
                    this.apiVersionResponseReceived = true
                    aapsLogger.error(LTag.PUMPCOMM, "Received ApiVersionResponse - problem with communication.")
                } else {
                    aapsLogger.info(TAG, "Discarding Message [code=${message.opCode()},class=${message.javaClass.simpleName}]")
                }
            }
        }

    }


    override fun onQualifyingEvents(events: Set<QualifyingEvent>) {
        aapsLogger.info(TAG, "QE: onReceiveQualifyingEvent: [${events.joinToString { it.name }}] (creating AAPS event)")
        // we store all qualifying events
        rxBus.send(EventHandleQualifyingEvent(events = events, dateTime = System.currentTimeMillis()))

        // if we receive ALARM or MALFUNCTION we handle it immediately, so that it can be displayed in AAPS. QE are still somewhat
        // unreliable, so if this is not picked up by QE it will be determined on 5 minute status read (fallback)
        if (events.contains(QualifyingEvent.ALARM) || events.contains(QualifyingEvent.MALFUNCTION)) {
            rxBus.send(EventRefreshPumpData(refreshEvents = listOf(RefreshData.PUMP_ALARMS)))
        }
    }


    override fun storedPairingCode(): String? {
        val pairingCode = pumpUtil.getStringPreferenceOrDefaultOrNull(TandemStringPreferenceKey.PumpPairCode, null)

        if (pairingCode.isNullOrBlank()) {
            aapsLogger.error(LTag.PUMPCOMM, "TandemCommMgr: onWaitingForPairingCode. It seems your Pairing code was not saved.")
            sendInvalidPairingCodeError()
            return null
        }
        return pairingCode
    }


    override fun onCriticalError(reason: TandemError?) {
        aapsLogger.error(TAG, "CF: Pump Critical Error: $reason")
        dataStore.postDebugLastTandemError(reason)

        // When a status response message has code non-zero
        // This can occur just because a precondition isn't met
        // (e.g., trying to fill tubing when haven't stopped insulin delivery)
        if (reason == TandemError.ERROR_RESPONSE) {
            pumpUtil.setError(PumpErrorType.CommunicationFailure, resourceHelper.gs(
                R.string.tandem_error_pump_error_response,
                reason.extra
            ))
        } else {
            pumpUtil.setError(PumpErrorType.CommunicationFailure, resourceHelper.gs(
                R.string.tandem_error_pump_critical_error,
                if (reason == null) "Unknown" else reason.message
            ))
            pumpUtil.errorType = PumpErrorType.PumpUnreachable

            // we currently look only for BT_CONNECTION_FAILED, might need to extend it
            if (reason != null && reason == TandemError.BT_CONNECTION_FAILED) {
                forceDisconnect(
                    onDisconnect = false,
                    tandemError = reason
                )
            }
        }
    }


    override fun onDisconnected(status: String?): Boolean {
        aapsLogger.error(TAG, "Pump Disconnected: $status")
        // Veto pumpX2's auto-reconnect when the queue/host intentionally disconnected:
        // the command queue owns the connection lifecycle, and an autonomous reconnect here
        // creates a zombie link that blocks the next real connectToPump(). Genuine RF drops
        // still return true and keep the 250ms auto-reconnect.
        val shouldReconnect = !plannedDisconnect
        aapsLogger.info(TAG, "onPumpDisconnected: plannedDisconnect=$plannedDisconnect -> pumpX2 reconnect=$shouldReconnect")
        forceDisconnect(onDisconnect = true,
                        hciStatus = status)
        plannedDisconnect = false
        return shouldReconnect
    }

    fun forceDisconnect(onDisconnect: Boolean, hciStatus: String? = null, tandemError: TandemError? = null) {
        aapsLogger.error(TAG, "forceDisconnect: onDisconnect=${onDisconnect}" +
            ", hciStatus=${hciStatus}, tandemError=${tandemError}, plannedDisconnect=$plannedDisconnect")
        pumpUtil.driverStatus = PumpDriverState.Disconnected
        // Unplanned drops must drop the connection flow too: PumpAvailabilitySync maps
        // (connected=false, running) to Unknown, which is the conservative gate state until
        // the link (and a status read) come back.
        publishDisconnectedState()
    }


    fun sendInvalidPairingCodeError() {
        // The plugin follows this status and tells the user.
        preferences.put(TandemIntPreferenceKey.PumpPairStatus, TandemPumpUtil.PAIR_STATUS_CODE_NOT_VALID)
        pumpUtil.errorType = PumpErrorType.PumpPairInvalidPairCode

        this.errorConnecting = true
    }


    fun isPumpFullyConnected() : Boolean {
        return operationMode==OperationMode.StandardOperation ||
            operationMode==OperationMode.ExternalListenerOperation
    }


    enum class OperationMode {
        None,
        ConnectionMode,
        StandardOperation,
        ExternalListenerOperation,
    }


}
