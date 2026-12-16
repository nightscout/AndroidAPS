package app.aaps.pump.tandem.common.driver.connector

import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateStatusResponse
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateStatusRequest
import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusSize
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.common.data.BasalProfileDto
import app.aaps.pump.common.data.PumpTimeDifferenceDto
import app.aaps.pump.common.defs.BolusData
import app.aaps.pump.common.defs.BolusType
import app.aaps.pump.common.defs.PumpConfigurationTypeInterface
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.common.driver.connector.PumpConnectorAbstract
import app.aaps.pump.common.driver.connector.commands.data.AdditionalResponseDataInterface
import app.aaps.pump.common.driver.connector.commands.data.CustomCommandTypeInterface
import app.aaps.pump.common.driver.connector.commands.data.FirmwareVersionInterface
import app.aaps.pump.common.driver.connector.commands.parameters.PumpHistoryFilterInterface
import app.aaps.pump.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.common.R as Rpc
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.common.comm.TandemDataConverter
import app.aaps.pump.tandem.common.data.PumpProfileDto
import app.aaps.pump.tandem.common.data.defs.QuickBolusType
import app.aaps.pump.tandem.common.data.defs.TandemCommandType
import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand.*
import app.aaps.pump.tandem.common.driver.connector.def.ControlCommandResponse
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.driver.connector.response.AlarmStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.AlertStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.HomeScreenMirrorDto
import app.aaps.pump.tandem.common.driver.tandemDataStore
import app.aaps.pump.tandem.common.driver.connector.response.MalfunctionStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.PumpGlobalsDto
import app.aaps.pump.tandem.common.driver.connector.response.PumpVersionDto
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.models.NotificationBundle
import com.jwoglom.pumpx2.pump.messages.models.StatusMessage
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeControlIQSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeTimeDateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DismissNotificationRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBasalLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBolusLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetQuickBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.StopTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BasalLimitSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBatteryV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBatteryV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.GlobalMaxBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.MalfunctionStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpFeaturesV1Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpFeaturesV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpVersionRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.ErrorResponse
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ChangeControlIQSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DismissNotificationResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBasalLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBolusLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetQuickBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BasalIQStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BasalLimitSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.GlobalMaxBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse.IDPSegmentStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.MalfunctionBitmaskStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpFeaturesV1Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpFeaturesV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import dev.zacsweers.metro.AppScope
import org.joda.time.DateTime
import java.time.Instant
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * All commands that will be supported need to be implemented here (look at PumpConnectorInterface), and they also need
 * to be added to supportedCommandsList.
 *
 * Any command will be used from TandemPumpConnectionManager, if it is not used there, then it doesn't need to be
 * implemented.
 */
@SingleIn(AppScope::class)
@Inject
class TandemPumpConnector(var tandemPumpStatus: TandemPumpStatus,
                          var tandemPumpUtil: TandemPumpUtil,
                          var rxBus: RxBus,
                          var resourceHelper: ResourceHelper,
                          var preferences: Preferences,
                          aapsLogger: AAPSLogger,
                          private var tandemDataConverter: TandemDataConverter,
                          var bolusProgressData: BolusProgressData,
                          private val linkFactory: TandemLinkFactory
): PumpConnectorAbstract(aapsLogger = aapsLogger) {

    private var tandemPumpCommunicationManager: TandemPumpCommunicationManager? = null
    var btAddressUsed: String? = null

    companion object {
        private var TAG = LTag.PUMPCOMM

        /** Stop polling a bolus after this long with no answer from the pump (pumpX2 also sends its own calls). */
        private const val NO_ANSWER_LIMIT_MS = 30_000L
        /** Stop polling when the bolus was not seen running in this time. */
        private const val NOT_STARTED_LIMIT_MS = 30_000L
        /** How often the last bolus is read while the pump does not show our bolus running. */
        private const val START_CHECK_INTERVAL_MS = 2_000L
        /** How often the last bolus is read after the poll, and the wait between the reads. */
        private const val LAST_BOLUS_READS = 3
        private const val LAST_BOLUS_READ_INTERVAL_MS = 1_000L
        /** About the slowest delivery seen (28.7 s per unit), with some margin. */
        private const val BOLUS_MS_PER_UNIT = 30_000.0
        private const val BOLUS_MARGIN_MS = 60_000L
    }


    fun getCommunicationManager(): TandemPumpCommunicationManager? {
        return tandemPumpCommunicationManager
    }


    override fun connectToPump(): Boolean {
        var newBtAddress = tandemPumpUtil
            .getStringPreferenceOrDefaultOrNull(TandemStringPreferenceKey.PumpAddress, null)

        aapsLogger.info(TAG, "connectToPump with $newBtAddress")

        if (!btAddressUsed.isNullOrEmpty()) {
            if (btAddressUsed.equals(newBtAddress)) {
                newBtAddress = null
            }
        } else {
            if (newBtAddress.isNullOrEmpty()) {
                return false
            }
        }

        if (!newBtAddress.isNullOrEmpty()) {
            // Disconnect any existing connection before creating a new manager
            // This ensures we start fresh, especially important after pairing
            if (tandemPumpCommunicationManager != null) {
                aapsLogger.info(TAG, "Disconnecting existing connection before creating new manager for $newBtAddress")
                tandemPumpCommunicationManager!!.disconnect()
                tandemPumpCommunicationManager = null
                btAddressUsed = null
            }

            this.tandemPumpCommunicationManager = TandemPumpCommunicationManager(
                aapsLogger = aapsLogger,
                pumpUtil = tandemPumpUtil,
                pumpStatus = tandemPumpStatus,
                rxBus = rxBus,
                preferences = preferences,
                resourceHelper = resourceHelper,
                address = newBtAddress,
                linkFactory = linkFactory
            )
            this.btAddressUsed = newBtAddress
            tandemPumpStatus.pumpAddress = newBtAddress
        }

        return getCommunicationManager()!!.connect()

    }


    override fun disconnectFromPump(dispose: Boolean): Boolean {
        aapsLogger.info(TAG, "disconnectFromPump")

        val c = getCommunicationManager()
        aapsLogger.info(
            TAG,
            "disconnectFromPump: start [manager=${c != null}, driverStatus=${tandemPumpUtil.driverStatus}, " +
                "preventReconnect=${tandemPumpUtil.preventReconnect}]"
        )
        btAddressUsed = null

        // c.disconnect() goes through forceResetBluetoothHandler(), which sets preventReconnect = true.
        // On dispose (the service is destroyed) that latch must not survive into the next start, so the
        // reset runs after the teardown, and also when an earlier teardown already released the manager.
        val result = c?.disconnect() ?: false
        if (c == null) {
            aapsLogger.warn(TAG, "disconnectFromPump: nothing to do, communication manager already destroyed")
        }
        if (dispose) {
            tandemPumpUtil.preventReconnect = false
            bolusId = 0
            activeBolusData = null
        }

        // Release the cached manager/address so the next connect builds a fresh one.
        // Without this, a subsequent wizard-driven re-pair reuses the torn-down instance.
        tandemPumpCommunicationManager = null

        aapsLogger.info(
            TAG,
            "disconnectFromPump: done, result=$result, preventReconnect=${tandemPumpUtil.preventReconnect}"
        )
        return result
    }


    override fun retrieveFirmwareVersion(): DataCommandResponse<FirmwareVersionInterface?> {
        val version = tandemPumpUtil.getStringPreferenceOrDefaultOrNull(
            TandemStringPreferenceKey.PumpApiVersion, null)

        aapsLogger.info(TAG, "retrieveFirmwareVersion result: $version")

        return DataCommandResponse(
            PumpCommandType.GetFirmwareVersion, true, null, this.tandemPumpStatus.tandemPumpFirmware)
    }


    override fun retrieveConfiguration(): DataCommandResponse<MutableMap<PumpConfigurationTypeInterface, Any>?> {

        aapsLogger.info(TAG, "retrieveConfiguration")

        val map:  MutableMap<PumpConfigurationTypeInterface, Any> = mutableMapOf()

        try {
            val comm = getCommunicationManager() ?: return DataCommandResponse(
                PumpCommandType.GetSettings, false, "Problem reading settings, no active communicationManager", map
            )
            addToSettings(TandemPumpSettingType.CONTROL_IQ_ENABLED, map, comm.sendCommand(getCorrectRequest(TandemCommandType.ControlIQInfo)))
            addToSettings(TandemPumpSettingType.BASAL_LIMIT, map, comm.sendCommand(BasalLimitSettingsRequest()))
            addToSettings(TandemPumpSettingType.MAX_BOLUS, map, comm.sendCommand(GlobalMaxBolusSettingsRequest()))
            addToSettings(TandemPumpSettingType.QUICK_BOLUS, map, comm.sendCommand(PumpGlobalsRequest()))

            if (this.tandemPumpStatus.tandemPumpFirmware.isSameVersion(TandemPumpApiVersion.VERSION_2_1_to_2_4)) {
                if (tandemPumpStatus.featuresV1==null) {
                    addToSettings(TandemPumpSettingType.PUMP_FEATURES_1, map, comm.sendCommand(PumpFeaturesV1Request()))
                }
            } else {
                if (tandemPumpStatus.featuresV2==null) {
                    addToSettings(TandemPumpSettingType.PUMP_FEATURES_2, map, comm.sendCommand(PumpFeaturesV2Request()))
                }
            }

            val settings = tandemPumpUtil.gson.toJson(map)

            aapsLogger.info(TAG, "retrieveConfiguration result: $settings")

            return DataCommandResponse(
                PumpCommandType.GetSettings, true, null, map
            )
        } catch(ex: Exception) {
            return DataCommandResponse(
                PumpCommandType.GetSettings, false, "Problem reading settings. Ex: $ex", map)
        }
    }


    private fun addToSettings(settingType: TandemPumpSettingType, settingsMap: MutableMap<PumpConfigurationTypeInterface, Any>, message: Message?) {

        when(message) {
            is ControlIQInfoV1Response -> {  settingsMap[settingType] = message.closedLoopEnabled }
            is ControlIQInfoV2Response -> {  settingsMap[settingType] = message.closedLoopEnabled }
            is BasalLimitSettingsResponse -> {  settingsMap[settingType] = message.basalLimit  }
            is GlobalMaxBolusSettingsResponse -> {  settingsMap[settingType] = message.maxBolus }
            is BasalIQStatusResponse  -> {  settingsMap[settingType] = message.basalIQStatusState  }
            is PumpGlobalsResponse    -> {  settingsMap[settingType] = message }
            is PumpFeaturesV2Response -> {
                settingsMap[settingType] = tandemPumpUtil.gson.toJson(message)
                tandemPumpStatus.featuresV2 = message
            }
            is PumpFeaturesV1Response -> {
                settingsMap[settingType] = tandemPumpUtil.gson.toJson(message)
                tandemPumpStatus.featuresV1 = message
            }
            is ErrorResponse          -> {
                aapsLogger.error(LTag.PUMPBTCOMM, "Problem with packets from Tandem: requestedCodeId=${message.requestCodeId}, errorCode: ${message.errorCode}")
                throw Exception("Problem with packets from Tandem: requestedCodeId=${message.requestCodeId}, errorCode: ${message.errorCode}")
            }
            null -> {
                aapsLogger.error(LTag.PUMPBTCOMM, "Received null response from Tandem for ${settingType.name}")
                throw Exception("Received null response from Tandem for ${settingType.name}")
            }
        }
    }


    override fun retrieveBatteryStatus(): DataCommandResponse<Int?> {

        aapsLogger.info(LTag.PUMPCOMM, "retrieveBatteryStatus")

        val responseData: DataCommandResponse<Int?> = sendAndReceivePumpData(
            PumpCommandType.GetBatteryStatus,
            getCorrectRequest(TandemCommandType.CurrentBattery))
        {   rawData -> tandemDataConverter.getBatteryResponse(rawData as CurrentBatteryAbstractResponse) }

        aapsLogger.info(TAG, "retrieveBatteryStatus result: ${responseData.value}")

        return responseData

    }


    override fun retrieveRemainingInsulin(): DataCommandResponse<Double?> {

        aapsLogger.info(LTag.PUMPCOMM, "retrieveRemainingInsulin")

        val responseData: DataCommandResponse<Double?> = sendAndReceivePumpData(
            PumpCommandType.GetRemainingInsulin,
            InsulinStatusRequest())
        {  rawContent -> tandemDataConverter.getInsulinStatus(rawContent as InsulinStatusResponse) }

        aapsLogger.info(TAG, "retrieveRemainingInsulin result: ${responseData.value}")

        return responseData
    }


    override fun getPumpHistory(): DataCommandResponse<List<Any>?> {
        // NOTE: pump history will be handled through HistoryRetriever
        return DataCommandResponse(
            PumpCommandType.GetHistory, false, "Command not implemented.", null)
    }


    var bolusId = 0
    var activeBolusData : BolusData? = null

    override fun sendBolus(detailedBolusInfo: DetailedBolusInfo): DataCommandResponse<BolusData?> {

        val bolusAmount = tandemPumpStatus.pumpType.determineCorrectBolusSize(detailedBolusInfo.insulin)

        activeBolusData = BolusData(amountImmediateRequested = bolusAmount,
                                    amountImmediateDelivered = 0.0,
                                    bolusType = if (detailedBolusInfo.bolusType==BS.Type.SMB) BolusType.NORMAL_SMB else BolusType.NORMAL
                                    )

        tandemPumpStatus.activeBolusData = activeBolusData

        sendBolusEvent(bolusEvent = TandemBolusEvent.Initiating,
                       fullAmount = detailedBolusInfo.insulin)

        val permissionResponseMessage: BolusPermissionResponse? = getCommunicationManager()?.sendCommand(
            BolusPermissionRequest()
        ) as BolusPermissionResponse?

        aapsLogger.debug(TAG, "BolusPermissionResponse: $permissionResponseMessage")

        if (permissionResponseMessage==null) {
            aapsLogger.error(TAG, "BolusPermissionResponse was not received." )

            return DataCommandResponse(
                PumpCommandType.SetBolus, false,
                "Error getting response from sending BolusPermissionResponse: null",
                null
            )
        }

        if (!permissionResponseMessage.isStatusOK) {
            aapsLogger.error(TAG, "BolusPermissionResponse status is not ok, with reason: ${permissionResponseMessage.nackReason.name}." )

            return DataCommandResponse(
                PumpCommandType.SetBolus, false,
                "BolusPermissionResponse status is not ok, with reason: ${permissionResponseMessage.nackReason.name}.",
                null
            )
        }

        // Kept apart from the shared bolusId: cancelBolus clears that one, and the pump's last bolus is compared
        // with this one at the end.
        val startedBolusId = permissionResponseMessage.bolusId
        bolusId = startedBolusId

        val volume = (bolusAmount * 1000).roundToLong() // no decimals
        val bolusCarbs = 0

        // The bolus ends here at the latest: the delivery time (about 30 s per unit) and a margin.
        val deadline = System.currentTimeMillis() + BOLUS_MARGIN_MS + (bolusAmount * BOLUS_MS_PER_UNIT).roundToLong()

        val bolusRequest = InitiateBolusRequest(volume, startedBolusId,
                                                BolusDeliveryHistoryLog.BolusType.NOW.mask(),
                                                0, 0,
                                                bolusCarbs, 0, 0)

        val bolusRequestResponse: InitiateBolusResponse? = getCommunicationManager()?.sendCommand(
            bolusRequest
        ) as InitiateBolusResponse?

        val initiated: Boolean

        if (bolusRequestResponse==null) {
            // The pump may have started the bolus, so we must ask it, not report a failure.
            aapsLogger.error(TAG, "InitiateBolusResponse was not received. Asking the pump if bolus $startedBolusId was started.")
            initiated = false
        } else {
            aapsLogger.debug(TAG, "BolusRequest: $bolusRequest and response: $bolusRequestResponse")

            if (!bolusRequestResponse.wasBolusInitiated()) {
                aapsLogger.error(TAG, "InitiateBolusResponse status was not ok, bolus was not started: status: ${bolusRequestResponse.statusType.name}." )
                bolusId = 0
                tandemPumpStatus.activeBolusData = null

                return DataCommandResponse(
                    PumpCommandType.SetBolus, false,
                    "InitiateBolusResponse status was not ok, bolus was not started: status: ${bolusRequestResponse.statusType.name}.",
                    null
                )
            }
            initiated = true
        }

        sendBolusEvent(bolusEvent = TandemBolusEvent.Preparing,
                       fullAmount = detailedBolusInfo.insulin)

        pollBolusUntilDone(startedBolusId, detailedBolusInfo.insulin, deadline)

        val result = settleBolus(startedBolusId, bolusAmount, detailedBolusInfo.insulin, initiated, deadline)
        bolusId = 0
        return result
    }


    /**
     * Polls `CurrentBolusStatusRequest` until the pump reports our bolus as done. It also returns when the pump
     * does not answer for [NO_ANSWER_LIMIT_MS], when the bolus did not start within [NOT_STARTED_LIMIT_MS], or
     * at the deadline. The caller then asks the pump with `settleBolus` what was given.
     */
    private fun pollBolusUntilDone(startedBolusId: Int, fullAmount: Double, deadline: Long) {

        val pollStartTime: Long = System.currentTimeMillis()
        var lastAnswerTime = pollStartTime
        var lastStartCheckTime = pollStartTime
        var deliveryStartTime: Long? = null
        var startedRequesting = false
        var bolusSeen = false

        val maxBolus = fullAmount - 0.01

        while (true) {

            Thread.sleep(500)

            val now = System.currentTimeMillis()

            if (now > deadline) {
                aapsLogger.warn(TAG, "Bolus $startedBolusId: not done at the deadline, stop polling.")
                return
            }

            val bolusStatusResponse = getCommunicationManager()
                ?.sendCommand(CurrentBolusStatusRequest()) as CurrentBolusStatusResponse?

            if (bolusStatusResponse==null) {
                aapsLogger.warn(TAG, "No response for CurrentBolusStatusResponse")
                if (now - lastAnswerTime >= NO_ANSWER_LIMIT_MS) {
                    aapsLogger.warn(TAG, "Bolus $startedBolusId: no answer for ${NO_ANSWER_LIMIT_MS / 1000} s, stop polling.")
                    return
                }
                continue
            }

            lastAnswerTime = now

            aapsLogger.warn(TAG, "Bolus Status Response:  ${bolusStatusResponse.status}")

            when (bolusStatusResponse.status) {
                CurrentBolusStatusResponse.CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID -> {
                    if (bolusSeen) {
                        val totalTimeSec = ((now - pollStartTime) / 1000).toInt()
                        aapsLogger.info(TAG, "Bolus delivered: amount=$fullAmount, bolusId=$startedBolusId, totalTimeSec=$totalTimeSec")
                        return
                    }

                    // The pump may not have started our bolus yet, or it went from REQUESTING to done between
                    // two polls. The last bolus tells which (every 2 s, not on each poll).
                    if (now - lastStartCheckTime >= START_CHECK_INTERVAL_MS) {
                        lastStartCheckTime = now
                        val lastBolus = getBolus()
                        if (lastBolus.isSuccess && lastBolus.value?.bolusId == startedBolusId.toLong()) {
                            aapsLogger.info(TAG, "Bolus $startedBolusId: done, DELIVERING was not seen.")
                            return
                        }
                    }

                    if (now - pollStartTime >= NOT_STARTED_LIMIT_MS) {
                        aapsLogger.warn(TAG, "Bolus $startedBolusId: not seen running in ${NOT_STARTED_LIMIT_MS / 1000} s, stop polling.")
                        return
                    }
                }

                CurrentBolusStatusResponse.CurrentBolusStatus.REQUESTING -> {
                    bolusSeen = true
                    if (!startedRequesting) {
                        startedRequesting = true
                        sendBolusEvent(bolusEvent = TandemBolusEvent.Requesting)
                    }
                }

                CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING -> {
                    bolusSeen = true

                    if (deliveryStartTime==null) {
                        bolusProgressData.enableStopDelivery(enabled = true)
                        deliveryStartTime = now
                        aapsLogger.debug(TAG, "Bolus status: ${bolusStatusResponse.status.name}")
                    } else {
                        val bolusTimeSec = ((now - deliveryStartTime) / 1000).toInt()
                        val avgRateUnder10u = 28.745858684009523
                        val avgRateOver10u = 11.200233479381131
                        val rateForBolus = when {
                            fullAmount >= 10 -> avgRateOver10u
                            else -> avgRateUnder10u
                        }

                        val bolusAmount = (bolusTimeSec / rateForBolus)

                        if (bolusAmount > maxBolus) {
                            aapsLogger.debug(TAG, "Bolus Delivering: Max $maxBolus U")
                            sendBolusEvent(bolusEvent = TandemBolusEvent.Delivering, amountBolus = maxBolus, fullAmount = fullAmount)
                        } else {
                            aapsLogger.debug(TAG, "Bolus Delivering: $bolusAmount U")
                            sendBolusEvent(bolusEvent = TandemBolusEvent.Delivering, amountBolus = bolusAmount, fullAmount = fullAmount)
                        }
                    }
                }

                else -> {
                    aapsLogger.debug(TAG, "Bolus status unknown: ${bolusStatusResponse.status.name}")
                }
            }
        }
    }


    /**
     * Asks the pump what happened to our bolus, after the poll ended in any way.
     *
     * 1. If the bolus still runs, poll again.
     * 2. Read the last bolus (`LastBolusStatusV2Request`) up to [LAST_BOLUS_READS] times. Our bolus id there
     *    gives the real amount.
     * 3. If the pump answered and the bolus was never started, it is not given. In every other case it is
     *    counted with the full amount, so no second bolus is given on top of it. The user is told, and the
     *    history read corrects the amount later (its record has the same pump id).
     */
    private fun settleBolus(startedBolusId: Int,
                            requested: Double,
                            fullAmount: Double,
                            initiated: Boolean,
                            deadline: Long): DataCommandResponse<BolusData?> {

        val current = getCommunicationManager()
            ?.sendCommand(CurrentBolusStatusRequest()) as CurrentBolusStatusResponse?

        var pumpAnswered = current != null

        if (current != null &&
            current.bolusId == startedBolusId &&
            current.status != CurrentBolusStatusResponse.CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID) {
            aapsLogger.info(TAG, "Bolus $startedBolusId still runs (${current.status}), poll again.")
            pollBolusUntilDone(startedBolusId, fullAmount, deadline)
        }

        for (read in 1..LAST_BOLUS_READS) {
            val lastBolus = getBolus()

            if (lastBolus.isSuccess) {
                pumpAnswered = true
                if (lastBolus.value?.bolusId == startedBolusId.toLong()) {
                    this.tandemPumpStatus.tandemLastBolus = lastBolus.value
                    sendBolusEvent(bolusEvent = TandemBolusEvent.DeliveryDone)
                    return lastBolus
                }
                aapsLogger.warn(TAG, "Bolus $startedBolusId: the last bolus on the pump is ${lastBolus.value?.bolusId} (read $read of $LAST_BOLUS_READS)")
            } else {
                aapsLogger.warn(TAG, "Bolus $startedBolusId: the last bolus could not be read (read $read of $LAST_BOLUS_READS)")
            }

            if (read < LAST_BOLUS_READS) {
                Thread.sleep(LAST_BOLUS_READ_INTERVAL_MS)
            }
        }

        if (!initiated && pumpAnswered) {
            aapsLogger.error(TAG, "Bolus $startedBolusId was not started: the pump answers and does not have it.")
            tandemPumpStatus.activeBolusData = null
            return DataCommandResponse(
                PumpCommandType.SetBolus, false,
                "Bolus was not started (InitiateBolusResponse was lost and the pump does not have the bolus).",
                null
            )
        }

        aapsLogger.error(TAG, "Bolus $startedBolusId could not be confirmed (initiated=$initiated, pumpAnswered=$pumpAnswered). Counted as given: $requested U.")
        tandemPumpUtil.sendNotification(TandemNotificationType.TandemBolusNotConfirmed)
        sendBolusEvent(bolusEvent = TandemBolusEvent.DeliveryDone)

        return DataCommandResponse(
            PumpCommandType.SetBolus, true, null,
            BolusData(amountImmediateRequested = requested,
                      amountImmediateDelivered = requested,
                      fullyDelivered = true,
                      bolusId = startedBolusId.toLong())
        )
    }


    fun sendBolusEvent(bolusEvent: TandemBolusEvent,
                       amountBolus: Double = 0.0,
                       fullAmount: Double = 0.0) {

        var amountBolus2 = amountBolus

        when(bolusEvent) {
            TandemBolusEvent.Initiating,
            TandemBolusEvent.Preparing,
            TandemBolusEvent.Requesting -> {
                // nothing needed
            }
            TandemBolusEvent.Delivering   -> {
                if (amountBolus2>fullAmount) {
                    amountBolus2 = fullAmount
                }

                // active bolus display
                activeBolusData!!.amountImmediateDelivered = amountBolus2
                tandemPumpStatus.activeBolusData = activeBolusData

                bolusProgressData.updateProgress(delivered = PumpInsulin(cU = amountBolus2))
            }
            TandemBolusEvent.DeliveryDone -> {
                tandemPumpStatus.activeBolusData = null

                bolusProgressData.updateProgress(percent = 100, status = TextRef.AndroidRes(Rpc.string.bolus_finished_post_bolus))
            }
        }

        aapsLogger.debug(TAG, "TandemBolusEvent: eventType=${bolusEvent}, delivered=${amountBolus2}")

    }


    enum class TandemBolusEvent {
        /**
         * Initiating: calling BolusPermissionRequest and InitiateBolusRequest commands
         */
        Initiating,

        /**
         * Preparing: between call to InitiateBolusRequest and when we receive data on CurrentBolusStatusRequest
         */
        Preparing,

        /**
         * Requesting: CurrentBolusStatusResponse.CurrentBolusStatus.REQUESTING (pump preparing piston)
         */
        Requesting,

        /**
         * Delivering: CurrentBolusStatusResponse.CurrentBolusStatus.DELIVERING (pump delivering insulin)
         */
        Delivering,

        /**
         * DeliveryDone: insulin delivered and pump bolus operation complete
         */
        DeliveryDone
    }


    fun getJsonStringFromObject(obj: Any) : String {
        return tandemPumpUtil.gson.toJson(obj)
    }


    override fun cancelBolus(bolusData: BolusData?): DataCommandResponse<AdditionalResponseDataInterface?> {
        if (bolusId==0) {
            aapsLogger.warn(TAG, "cancelBolus: no BolusId found, fetching the active bolus ID as fallback")

            val currentBolus: CurrentBolusStatusResponse? = getCommunicationManager()?.sendCommand(CurrentBolusStatusRequest()) as CurrentBolusStatusResponse?
            aapsLogger.warn(TAG, "cancelBolus: current bolus: $currentBolus")

            if (currentBolus == null || currentBolus.status == CurrentBolusStatusResponse.CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID) {

                return DataCommandResponse(
                    PumpCommandType.CancelBolus, false, "No Bolus Id found, bolus either already finished or did not occur",
                    null
                )
            }

            bolusId = currentBolus.bolusId
        } else {
            aapsLogger.info(TAG, "cancelBolus (bolusId=$bolusId)")
        }

        val responseMessage: CancelBolusResponse? = getCommunicationManager()?.sendCommand(CancelBolusRequest(bolusId))
            as CancelBolusResponse?

        aapsLogger.debug(TAG, "cancelBolus responseMessage: $responseMessage ")


        return if (responseMessage != null && responseMessage.status == CancelBolusResponse.CancelStatus.SUCCESS) {
            bolusId = 0
            DataCommandResponse(
                PumpCommandType.CancelBolus,
                true,
                null,
                null
            )
        } else {
            bolusId = 0
            DataCommandResponse(
                PumpCommandType.CancelBolus,
                false,
                "Error cancelling bolus, got status ${responseMessage?.statusId}: $responseMessage",
                null
            )
        }
    }


    override fun getBolus(): DataCommandResponse<BolusData?> {

        aapsLogger.info(LTag.PUMPCOMM, "getBolus")

        val responseData: DataCommandResponse<BolusData?> = sendAndReceivePumpData(
            PumpCommandType.GetBolus,
            LastBolusStatusV2Request())
        {  rawContent -> tandemDataConverter.getBolus(rawContent as LastBolusStatusV2Response) }

        aapsLogger.info(TAG, "getBolus result: ${responseData.value}")

        return responseData

    }


    override fun retrieveTemporaryBasal(): DataCommandResponse<TempBasalPair?> {

        aapsLogger.info(LTag.PUMPCOMM, "retrieveTemporaryBasal")

        // TempRateStatusRequest gives the TBR with its tempRateId (a real Mobi answers it, seen 2026-12-15).
        val statusData: DataCommandResponse<TempBasalPair?> = sendAndReceivePumpData(
            PumpCommandType.GetTemporaryBasal,
            TempRateStatusRequest())
        {  rawContent -> tandemDataConverter.getTempBasalRate(rawContent as TempRateStatusResponse) }

        if (statusData.isSuccess) {
            return statusData
        }

        // No answer: TempRateRequest gives the TBR without its id.
        aapsLogger.warn(LTag.PUMPCOMM, "retrieveTemporaryBasal - no answer to TempRateStatusRequest, reading TempRateRequest")

        val responseData: DataCommandResponse<TempBasalPair?> = sendAndReceivePumpData(
            PumpCommandType.GetTemporaryBasal,
            TempRateRequest())
        {  rawContent -> tandemDataConverter.getTempBasalRate(rawContent as TempRateResponse) }

        return responseData

    }


    override fun sendTemporaryBasal(value: Int, duration: Int): DataCommandResponse<TempBasalPair?> {

        aapsLogger.info(LTag.PUMPCOMM, "sendTemporaryBasal [amount=$value,duration=$duration]")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support TBR, running open loop.")
            return super.sendTemporaryBasal(value, duration)
        }

        val responseMessage: SetTempRateResponse? = getCommunicationManager()?.sendCommand(
            SetTempRateRequest(duration, value)) as SetTempRateResponse?

        if (responseMessage!=null) {

            aapsLogger.info(TAG, "setTempBasalRate [duration=${duration},amount=${value},id=${responseMessage.tempRateId}]: isSuccess=${responseMessage.isStatusOK}")

            val tbr = TempBasalPair(insulinRate = value.toDouble(),
                                    isPercent = true,
                                    durationMinutes = duration,
                                    start = System.currentTimeMillis())

            tbr.id = responseMessage.tempRateId.toLong()

            return DataCommandResponse(
                PumpCommandType.SetTemporaryBasal, responseMessage.isStatusOK,
                if (responseMessage.isStatusOK) null else "Error sending TBR: status=${responseMessage.status}",
                tbr
            )
        } else {
            return DataCommandResponse(
                PumpCommandType.SetTemporaryBasal, false,
                "Error getting response from sending TBR: null",
                null
            )
        }
    }


    override fun cancelTemporaryBasal(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "cancelTemporaryBasal")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support cancelTBR, running closed loop.")
            return super.cancelTemporaryBasal()
        }

        val responseMessage: StopTempRateResponse? = getCommunicationManager()
            ?.sendCommand(StopTempRateRequest()) as StopTempRateResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                commandType = PumpCommandType.CancelTemporaryBasal, responseMessage.isStatusOK,
                errorDescription = if (responseMessage.isStatusOK) null else "Error sending cancelTBR: status=${responseMessage.status}",
                value = ControlCommandResponse(responseMessage.tempRateId, responseMessage.status)
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CancelTemporaryBasal, false,
                "Error getting response from sending cancelTBR: null",
                null
            )
        }
    }


    override fun retrieveBasalProfile(): DataCommandResponse<BasalProfileDto?> {

        val pumpProfileDto = getBasalProfileInternal()

        if (pumpProfileDto.success) {
            val basalProfileResponse = tandemDataConverter.getBasalProfileResponse(pumpProfileDto)
            return basalProfileResponse
        } else {
            return DataCommandResponse(PumpCommandType.GetBasalProfile, false, pumpProfileDto.errorDescription, null)
        }

    }


    fun getBasalProfileInternal(): PumpProfileDto {

        aapsLogger.info(LTag.PUMPCOMM, "getBasalProfileInternal - getBasal Profile from Pump")

        val pumpProfileDto: PumpProfileDto = getInitialBasalProfileConfiguration()

        if (!pumpProfileDto.success || pumpProfileDto.isNewScenario) {
            return pumpProfileDto
        }

        val numberOfSegments = pumpProfileDto.idpSettingsResponse!!.numberOfProfileSegments

        aapsLogger.debug(LTag.PUMPCOMM, "IDPSettings has $numberOfSegments segments.")

        var responseMessage : Message?
        var responseText : String?
        val idpId = pumpProfileDto.activeIdpId!!

        for (i in 0..<numberOfSegments) {

            aapsLogger.debug(LTag.PUMPCOMM, "IDPSegmentRequest [idpId=$idpId, segmentIndex=$i]")

            responseMessage = getCommunicationManager()
                ?.sendCommand(IDPSegmentRequest(idpId, i))

            responseText = checkResponse(responseMessage, "IDPSegmentRequest [idpId=${idpId}, segmentNumber=${i}]")

            if (responseText!=null) {
                pumpProfileDto.success = false
                pumpProfileDto.errorDescription = responseText
                return pumpProfileDto
            } else {
                val rspMsg = responseMessage as IDPSegmentResponse
                pumpProfileDto.mapSegments[i] = rspMsg
            }
        }

        val gsonText = tandemPumpUtil.gson.toJson(pumpProfileDto)

        aapsLogger.debug(LTag.PUMPCOMM, "PumpProfileDto: $gsonText")

        return pumpProfileDto
    }


    private fun checkResponse(responseMessage: Message?, description: String): String? {
        return when (responseMessage) {
            null             -> {
                val responseText = "Response for $description was null (timeout or some other problem)."
                aapsLogger.error(TAG, responseText)
                responseText
            }

            is ErrorResponse -> {
                val errorResponse: ErrorResponse = responseMessage
                val responseText = "Received Error Response: ${errorResponse.errorCode.name} on ${description}."
                aapsLogger.error(TAG, responseText)
                responseText
            }

            is StatusMessage if !responseMessage.isStatusOK -> {
                val responseText = "Operation was not successful on ${description}."
                aapsLogger.error(TAG, responseText)
                responseText
            }

            else                                            -> {
                null
            }
        }
    }


    fun getInitialBasalProfileConfiguration(): PumpProfileDto {

        var responseMessage: Message? = getCommunicationManager()
            ?.sendCommand(ProfileStatusRequest())

        var responseText = checkResponse(responseMessage, "ProfileStatusRequest")

        val pumpProfileDto = PumpProfileDto()

        if (responseText!=null) {
            pumpProfileDto.success = false
            pumpProfileDto.errorDescription = responseText
            return pumpProfileDto
        }

        pumpProfileDto.profileStatusResponse = responseMessage as ProfileStatusResponse

        val idpId = pumpProfileDto.profileStatusResponse!!.idpSlot0Id

        pumpProfileDto.activeIdpId = idpId

        aapsLogger.debug(TAG, "IdpId of idpSlot0Id: $idpId")

        if (idpId==-1) {
            aapsLogger.info(TAG, "No profiles exists on pump, NEW scenario needs to run")
            pumpProfileDto.isNewScenario = true
            return pumpProfileDto
        }

        responseMessage = getCommunicationManager()
            ?.sendCommand(IDPSettingsRequest(idpId))

        responseText = checkResponse(responseMessage, "IDPSettingsRequest (idpId=${idpId}")

        if (responseText!=null) {
            pumpProfileDto.success = false
            pumpProfileDto.errorDescription = responseText
            return pumpProfileDto
        }

        pumpProfileDto.idpSettingsResponse = responseMessage as IDPSettingsResponse

        return pumpProfileDto

    }


    val idpStatusId = IDPSegmentStatus.toBitmask(IDPSegmentStatus.BASAL_RATE,
                                                 IDPSegmentStatus.START_TIME,
                                                 IDPSegmentStatus.CARB_RATIO,
                                                 IDPSegmentStatus.TARGET_BG,
                                                 IDPSegmentStatus.CORRECTION_FACTOR)


    override fun sendBasalProfile(profile: Profile): DataCommandResponse<Boolean?> {

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support sendBasalProfile, running open loop.")
            return super.sendBasalProfile(profile)
        }

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - getBasal Profile from Pump")

        val pumpProfileDto = getBasalProfileInternal()

        if (!pumpProfileDto.success) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile: ERROR:  NOT SUCCESS - ${pumpProfileDto.errorDescription}")

            return DataCommandResponse(PumpCommandType.SetBasalProfile, false, pumpProfileDto.errorDescription, null)
        }

        val idpSegments = tandemDataConverter.getIDPSegmentsFromProfile(profile)

        if (idpSegments.size> TandemPumpUtil.MAX_BOLUS_SEGMENTS) {
            val errorMsg = "sendBasalProfile - You have more than ${TandemPumpUtil.MAX_BOLUS_SEGMENTS} basal segments. Profile must be adjusted to have only ${TandemPumpUtil.MAX_BOLUS_SEGMENTS} segments."
            aapsLogger.error(LTag.PUMPCOMM, errorMsg)
            tandemPumpUtil.sendNotification(TandemNotificationType.TandemBasalProfileError)
            return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                       success = false,
                                       errorDescription = errorMsg,
                                       value = null)
        }

        val gsonText = tandemPumpUtil.gson.toJson(idpSegments)
        aapsLogger.debug(LTag.PUMPCOMM, "sendBasalProfile - Converted segments: $gsonText")

        var responseText : String?
        var success = false

        if (pumpProfileDto.isNewScenario) {

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - NEW Scenario - Create Initial IDP")

            val createIDPRequest = CreateIDPRequest("AAPS Profile",
                                                  idpSegments[0].profileCarbRatio.toInt(),
                                                  idpSegments[0].profileBasalRate,
                                                  idpSegments[0].profileTargetBG,
                                                  idpSegments[0].profileISF,
                                                  ((profile.iCfg?.dia ?: 0.0) * 60.0).roundToInt(),
                                                  0) // for AAPS profile we are setting this to 0

            val responseMessage = getCommunicationManager()?.sendCommand(createIDPRequest) as CreateIDPResponse?

            responseText = checkResponse(responseMessage, "sendBasalProfile - NEW Scenario - Create Initial IDP")

            if (responseText!=null || responseMessage == null) {
                aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile: ERROR: $responseText  - NEW Scenario - Create Initial IDP")

                return DataCommandResponse(PumpCommandType.SetBasalProfile, false, responseText, false)
            }

            pumpProfileDto.activeIdpId = responseMessage.newIdpId

            success = responseMessage.isStatusOK

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - Create Initial IDP - Status: success=$success")

        } else {
            // delete all segments excepts first one
            if (pumpProfileDto.mapSegments.size>1) {
                for (index in (pumpProfileDto.mapSegments.size-1) downTo 1) {
                    val deleteIDPSegment = deleteIDPSegment(pumpProfileDto.mapSegments[index]!!, index)
                    if (!deleteIDPSegment) {
                        return DataCommandResponse(PumpCommandType.SetBasalProfile, false, "Failed to delete basal segment $index", false)
                    }
                }
            }
        }

        val idpId = pumpProfileDto.activeIdpId!!

        val segmentCount = idpSegments.size-1

        for(index in 0..segmentCount) {

            val operation = if (pumpProfileDto.isNewScenario || index>0)
                SetIDPSegmentRequest.IDPSegmentOperation.CREATE_SEGMENT
            else
                SetIDPSegmentRequest.IDPSegmentOperation.MODIFY_SEGMENT_ID

            if (pumpProfileDto.isNewScenario && index==0) {
                continue // if we have new scenario we already created 1st segment when we created profile
            }

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest [index=${index},operation=${operation}]")

            val setSegment = SetIDPSegmentRequest(idpId, 0, 0, operation,
                                                  idpSegments[index].profileStartTime,
                                                  idpSegments[index].profileBasalRate,
                                                  idpSegments[index].profileCarbRatio,
                                                  idpSegments[index].profileTargetBG,
                                                  idpSegments[index].profileISF,
                                                  idpStatusId)

            val responseMessage = getCommunicationManager()?.sendCommand(setSegment) as SetIDPSegmentResponse?

            responseText = checkResponse(responseMessage, "sendBasalProfile - SetIDPSegmentRequest (idpId=${idpId},segmentIndex=$index)")

            if (responseText!=null || responseMessage == null) {
                aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile: ERROR:  $responseText    SetIDPSegmentRequest [index=${index},operation=$operation]")

                return DataCommandResponse(PumpCommandType.SetBasalProfile, false, responseText, false)
            }

            success = responseMessage.isStatusOK

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[index=${index},operation=$operation] Status: success=$success")

        }

        return DataCommandResponse(PumpCommandType.SetBasalProfile, success, if (success) null else "Problem setting basal profile.", success)
    }


    private fun deleteIDPSegment(idpSegment: IDPSegmentResponse, index: Int): Boolean {

        val setSegment = SetIDPSegmentRequest(idpSegment.idpId, 0, index, SetIDPSegmentRequest.IDPSegmentOperation.DELETE_SEGMENT_ID,
                                              idpSegment.profileStartTime, idpSegment.profileBasalRate,
                                              idpSegment.profileCarbRatio, idpSegment.profileTargetBG, idpSegment.profileISF,
                                              idpStatusId)

        val responseMessage = getCommunicationManager()?.sendCommand(setSegment) as SetIDPSegmentResponse?

        val responseText = checkResponse(responseMessage, "SetIDPSegmentRequest [idpId=${idpSegment.idpId},segmentIndex=$index]")

        if (responseText!=null) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest: ERROR: $responseText - SetIDPSegmentRequest [index=${index},operation=DELETE_SEGMENT_ID]")
            return false
        }

        val success = responseMessage?.isStatusOK == true

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[segmentIndex=$index,op=DELETE_SEGMENT_ID] Status: success=$success")

        return success
    }


    override fun getTime(): DataCommandResponse<PumpTimeDifferenceDto?> {

        aapsLogger.info(LTag.PUMPCOMM, "getTime")

        val responseMessage = getCommunicationManager()?.sendCommand(TimeSinceResetRequest())
            as TimeSinceResetResponse?

        val responseText = checkResponse(responseMessage, "TimeSinceResetRequest")

        if (responseText!=null) {
            return DataCommandResponse(PumpCommandType.GetTime, false, responseText, null)
        }

        val dtPump = DateTime(responseMessage!!.currentTimeInstant.toEpochMilli())

        val pumpTimeDifference = PumpTimeDifferenceDto(DateTime.now(), dtPump)

        return DataCommandResponse(PumpCommandType.GetTime, true,
                                   null,
                                   pumpTimeDifference)
    }


    override fun setTime(): DataCommandResponse<Boolean?> {

        aapsLogger.info(LTag.PUMPCOMM, "setTime")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support setTime, running open loop.")
            return super.setTime()
        }

        val responseMessage = getCommunicationManager()?.sendCommand(ChangeTimeDateRequest(Instant.now())) as StatusMessage?


        val responseText = checkResponse(responseMessage, "ChangeTimeDateRequest")

        if (responseText!=null || responseMessage == null) {
            return DataCommandResponse(PumpCommandType.SetTime, false, responseText, false)
        }

        return DataCommandResponse(PumpCommandType.SetTime, responseMessage.status==0,
                                   if (responseMessage.status==0) null else "Error sending ChangeTimeDate: status=${responseMessage.status}",
                                   responseMessage.status==0)
    }


    override fun getFilteredPumpHistory(filter: PumpHistoryFilterInterface): DataCommandResponse<List<Any>?> {
        // pump history will be done through HistoryRetriever, so this method won't be implemented
        return DataCommandResponse(
            PumpCommandType.GetHistory, true, null, listOf())
    }


    override fun getPumpStatus(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "getPumpStatus")

        val responseMessage: HomeScreenMirrorResponse? = getCommunicationManager()
            ?.sendCommand(HomeScreenMirrorRequest()) as HomeScreenMirrorResponse?

        return if (responseMessage!=null) {
            val homeScreenMirrorDto = HomeScreenMirrorDto()
            homeScreenMirrorDto.parse(responseMessage.cargo)

            tandemPumpStatus.pumpStatusMirror = homeScreenMirrorDto
            val runningState = if (homeScreenMirrorDto.basalStatusIcon ==
                HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND) PumpRunningState.Suspended
            else PumpRunningState.Running
            tandemPumpStatus.pumpRunningState = runningState
            // Mirror to UI LiveData so the UI reflects loop-observed state.
            tandemDataStore.postPumpRunningState(runningState)

            // A successful status read proves the link is up. If pumpConnectedFlow is still
            // false (stale after a drop whose auto-reconnect bypassed connect()), repair it
            // here so the availability gate resolves within one status cycle instead of
            // blocking delivery (TBR/bolus) for hours.
            if (!tandemPumpStatus.pumpConnectedFlow.value) {
                aapsLogger.error(LTag.PUMP, "getPumpStatus: status read succeeded but pumpConnectedFlow is false — repairing stale connection state")
                tandemPumpStatus.pumpConnectedFlow.value = true
                tandemDataStore.postPumpConnected(true)
            }

            // A successful status read likewise invalidates error state recorded against the
            // previous link, and recovers a driverStatus latched at ErrorCommunicatingWithPump
            // by a mid-link failure (no reconnect occurred, so TimeSinceReset never fired).
            // The PumpUtil errorType latch itself is core-frozen; its consumers are latch-tolerant.
            if (tandemPumpUtil.errorType != null || tandemPumpUtil.errorDetails.isNotEmpty()) {
                val latchedType = tandemPumpUtil.errorType
                val clearedDetails = tandemPumpUtil.errorDetails
                tandemPumpUtil.clearErrorDetails()
                aapsLogger.warn(
                    LTag.PUMP,
                    "getPumpStatus success: cleared error details='${clearedDetails.take(100)}' " +
                        "(core errorType latch left as-is: $latchedType)"
                )
            }
            if (tandemPumpUtil.driverStatus == PumpDriverState.ErrorCommunicatingWithPump) {
                tandemPumpUtil.resetDriverStatusToConnected()
                aapsLogger.error(LTag.PUMP, "getPumpStatus: driverStatus was latched at ErrorCommunicatingWithPump despite a successful status read — resetting to Connected")
            }

            DataCommandResponse(
                PumpCommandType.GetPumpStatus, true,
                null,
                homeScreenMirrorDto
            )
        } else {
            DataCommandResponse(
                PumpCommandType.GetPumpStatus, false,
                "Error getting status from Pump: null",
                null
            )
        }
    }


    override fun executeCustomCommand(commandType: CustomCommandTypeInterface, data: Any?): DataCommandResponse<AdditionalResponseDataInterface?> {
        val commandTypeInternal = commandType as TandemCustomCommand

        return when(commandTypeInternal) {
            SET_MAX_BOLUS      -> setMaxBolus(data as Int)
            SET_MAX_BASAL      -> setMaxBasal(data as Int)
            SET_CONTROL_IQ     -> setControlIQDisabled()
            GET_PUMP_INFO      -> getPumpInfo()
            GET_ALERTS         -> getAlerts()
            GET_ALARMS         -> getAlarms()
            DISMISS_ALERT      -> dismissNotificationAlert(data as Long)
            SET_QUICK_BOLUS    -> setQuickBolus(data as QuickBolusType)
            GET_MALFUNCTIONS   -> getMalfunctions()
            else               -> {
                aapsLogger.error(TAG, "Unhandled Custom Command: ${commandType.name}")
                DataCommandResponse(
                    PumpCommandType.CustomCommand, false, "Command ${commandType.getKey()} not available.", null)
            }
        }

    }


    private fun dismissNotificationAlert(value: Long): DataCommandResponse<AdditionalResponseDataInterface?> {
        return dismissNotification(DismissNotificationRequest.NotificationType.ALERT, value)
    }


    private fun dismissNotification(notificationType: DismissNotificationRequest.NotificationType, notificationId: Long ): DataCommandResponse<AdditionalResponseDataInterface?> {

        val dismissNotificationRequest = DismissNotificationRequest(
            notificationType,
            notificationId
        )

        val details = "[type=${notificationType.name},id=$notificationId]"

        aapsLogger.info(LTag.PUMPCOMM, "dismissNotification $details")

        val responseMessage: DismissNotificationResponse? = getCommunicationManager()
            ?.sendCommand(dismissNotificationRequest) as DismissNotificationResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                PumpCommandType.CustomCommand, responseMessage.isStatusOK,
                if (responseMessage.isStatusOK) null else "Error sending dismissNotification $details: status=${responseMessage.status}",
                null
            )
        } else {
            aapsLogger.error(TAG, "Error getting response from sending dismissNotification $details: null")
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending dismissNotification $details: null",
                null
            )
        }
    }


    private fun getPumpInfo(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(TAG, "getPumpInfo")

        val responseMessage: PumpVersionResponse? = getCommunicationManager()
            ?.sendCommand(PumpVersionRequest()) as PumpVersionResponse?

        if (responseMessage!=null) {

            val pumpInfo = PumpVersionDto()
            pumpInfo.parse(responseMessage.cargo)

            return DataCommandResponse(
                PumpCommandType.CustomCommand, success = true,
                null,
                pumpInfo
            )
        } else {
            return DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending PumpVersionRequest: null",
                null
            )
        }
    }


    private fun setMaxBolus(bolusAmount: Int): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "setMaxBolus [bolusAmount=$bolusAmount]")

        val responseMessage: SetMaxBolusLimitResponse? = getCommunicationManager()
            ?.sendCommand(SetMaxBolusLimitRequest(
                InsulinUnit.from1To1000(bolusAmount.toDouble()).toInt()
            )) as SetMaxBolusLimitResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                PumpCommandType.CustomCommand, responseMessage.isStatusOK,
                if (responseMessage.isStatusOK) null else "Error sending SetMaxBolusLimit(maxBolus=${bolusAmount}): status=${responseMessage.status}",
                null
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending SetMaxBolusLimit: null",
                null
            )
        }
    }


    private fun getAlerts(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "getAlerts")

        val responseMessage: AlertStatusResponse? = getCommunicationManager()
            ?.sendCommand(AlertStatusRequest()) as AlertStatusResponse?

        return if (responseMessage!=null) {

            val alertStatusDto = AlertStatusDto()
            alertStatusDto.parse(responseMessage.cargo)

            DataCommandResponse(
                PumpCommandType.CustomCommand, true,
                null,
                alertStatusDto
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending AlertStatusRequest: null",
                null
            )
        }
    }


    private fun getAlarms(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "getAlerts")

        val responseMessage: AlarmStatusResponse? = getCommunicationManager()
            ?.sendCommand(AlarmStatusRequest()) as AlarmStatusResponse?

        if (responseMessage!=null) {

            val alarmStatusDto = AlarmStatusDto()
            alarmStatusDto.parse(responseMessage.cargo)

            return DataCommandResponse(
                PumpCommandType.CustomCommand, true,
                null,
                alarmStatusDto
            )
        } else {
            return DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending AlarmStatusRequest: null",
                null
            )
        }
    }


    private fun getMalfunctions(): DataCommandResponse<AdditionalResponseDataInterface?> {
        // NOTE: MalfunctionStatusResponse returns data which is not always necessarily
        // reflective of an actual malfunction. If the codeA matches an active alarm or alert,
        // we ignore the malfunction in favor of notifying for that specific alert code.
        // As a result, we will actually re-fetch the current alarm and alert state here
        // to then use pumpx2's NotificationBundle filtering logic to prevent errant notifications.
        aapsLogger.info(LTag.PUMPCOMM, "getMalfunctions")

        val responseMessage: MalfunctionBitmaskStatusResponse? = getCommunicationManager()
            ?.sendCommand(MalfunctionStatusRequest()) as MalfunctionBitmaskStatusResponse?

        return if (responseMessage!=null) {

            val bundle = NotificationBundle()
            val alertResponse: AlertStatusResponse? = getCommunicationManager()
                ?.sendCommand(AlertStatusRequest()) as AlertStatusResponse?
            if (alertResponse != null) {
                bundle.add(alertResponse)
            }

            val alarmResponse: AlarmStatusResponse? = getCommunicationManager()
                ?.sendCommand(AlarmStatusRequest()) as AlarmStatusResponse?
            if (alarmResponse != null) {
                bundle.add(alarmResponse)
            }

            // if after adding the malfunction response to the bundle
            // it is automatically excluded, then ignore it
            bundle.add(responseMessage)
            val malfunctionMatchesActiveAlertOrAlarm = bundle.get().none { it is MalfunctionBitmaskStatusResponse }

            val malfunctionStatusDto = MalfunctionStatusDto(malfunctionMatchesActiveAlertOrAlarm)
            malfunctionStatusDto.parse(responseMessage.cargo)


            DataCommandResponse(
                PumpCommandType.CustomCommand, true,
                null,
                malfunctionStatusDto
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending MalfunctionStatusRequest: null",
                null
            )
        }
    }


    private fun getQuickBolus(): DataCommandResponse<AdditionalResponseDataInterface?> {

        val responseMessage: PumpGlobalsResponse? = getCommunicationManager()
            ?.sendCommand((PumpGlobalsRequest())) as PumpGlobalsResponse?

        return if (responseMessage!=null) {

            val pumpGlobalsDto = PumpGlobalsDto()
            pumpGlobalsDto.parse(responseMessage.cargo)

            DataCommandResponse(
                PumpCommandType.CustomCommand, true,
                null,
                pumpGlobalsDto
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response for getQuickBolus: null",
                null
            )
        }
    }



    /**
     * @param basalAmount units
     */
    private fun setMaxBasal(basalAmount: Int): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "setMaxBasal [basalAmount=$basalAmount]")

        // units -> milliunits
        val newMaxBasalLimit = SetMaxBasalLimitRequest((basalAmount * 1000).toLong())

        val responseMessage: SetMaxBasalLimitResponse? = getCommunicationManager()
            ?.sendCommand(newMaxBasalLimit) as SetMaxBasalLimitResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                PumpCommandType.CustomCommand, responseMessage.status==0,
                if (responseMessage.status==0) null else "Error sending SetMaxBasalLimit(maxBasal=${basalAmount}): status=${responseMessage.status}",
                null
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending SetMaxBasalLimit: null",
                null
            )
        }
    }


    private fun setQuickBolus(quickBolusType: QuickBolusType): DataCommandResponse<AdditionalResponseDataInterface?> {
        aapsLogger.info(LTag.PUMPCOMM, "set QuickBolus [quickBolus=$quickBolusType]")

        val quickBolusIncrement = SetQuickBolusSettingsRequest.QuickBolusIncrement.valueOf(quickBolusType.name)

        val responseMessage: SetQuickBolusSettingsResponse? = getCommunicationManager()
            ?.sendCommand(SetQuickBolusSettingsRequest(quickBolusIncrement)) as SetQuickBolusSettingsResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                PumpCommandType.CustomCommand, responseMessage.status==0,
                if (responseMessage.status==0) null else "Error sending SetQuickBolusSettings(quickBolus=$quickBolusType): status=${responseMessage.status}",
                null
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending SetQuickBolusSettings: null",
                null
            )
        }
    }


    private fun setControlIQDisabled(): DataCommandResponse<AdditionalResponseDataInterface?> {

        aapsLogger.info(LTag.PUMPCOMM, "setControlIQDisabled")

        val responseMessage: ChangeControlIQSettingsResponse? = getCommunicationManager()
            ?.sendCommand(ChangeControlIQSettingsRequest(false, 0, 0)) as ChangeControlIQSettingsResponse?

        return if (responseMessage!=null) {
            DataCommandResponse(
                PumpCommandType.CustomCommand, responseMessage.isStatusOK,
                if (responseMessage.isStatusOK) null else "Error sending ChangeControlIQSettings(enabled=false): status=${responseMessage.status}",
                null
            )
        } else {
            DataCommandResponse(
                PumpCommandType.CustomCommand, false,
                "Error getting response from sending ChangeControlIQSettings: null",
                null
            )
        }
    }


    private inline fun <reified T>  sendAndReceivePumpData(commandType: PumpCommandType,
                                                           requestMessage: Message,
                                                           decode: (responseMessage: Message) -> T
    ): T {

        aapsLogger.debug(TAG, "sendAndReceivePumpData for $commandType  - Request message: ${requestMessage.javaClass.name}")

        val responseMessage: Message? = getCommunicationManager()?.sendCommand(requestMessage)

        aapsLogger.debug(TAG, "sendAndReceivePumpData: Response: $responseMessage")

        return when (responseMessage) {
            null             -> {
                DataCommandResponse(
                    commandType, false, "Error communicating with pump (timeout).", null
                ) as T
            }
            is ErrorResponse -> {
                DataCommandResponse(
                    commandType, false, "Error communicating with pump. Error: ${responseMessage.errorCode.name}", null
                ) as T
            }

            else             -> {
                val response = decode(responseMessage)
                response
            }
        }
    }


    private fun getCorrectRequest(command: TandemCommandType): Message {

        return when (this.tandemPumpStatus.tandemPumpFirmware) {
            TandemPumpApiVersion.VERSION_2_1_to_2_4 -> {
                when (command) {
                    TandemCommandType.ControlIQInfo  -> ControlIQInfoV1Request()
                    TandemCommandType.CurrentBattery -> CurrentBatteryV1Request()
                }
            }
            // TandemPumpApiVersion.Unknown            -> {
            //     throw Exception("Unidentified version: ${this.tandemPumpStatus.tandemPumpFirmware} - ${tandemPumpStatus.apiVersionResponse?.apiVersion}")
            // }
            else                                    -> {
                when (command) {
                    TandemCommandType.ControlIQInfo  -> ControlIQInfoV2Request()
                    TandemCommandType.CurrentBattery -> CurrentBatteryV2Request()
                }
            }
        }
    }


    override fun getSupportedCommands(): Set<PumpCommandType> {
        return setOf(
            PumpCommandType.GetFirmwareVersion,
            PumpCommandType.GetRemainingInsulin,
            PumpCommandType.GetTime,
            PumpCommandType.SetTime,
            PumpCommandType.GetSettings,
            PumpCommandType.GetBatteryStatus,
            PumpCommandType.GetTemporaryBasal,
            PumpCommandType.SetTemporaryBasal,
            PumpCommandType.CancelTemporaryBasal
        )
    }


    fun isConnected(): Boolean {
        return tandemPumpCommunicationManager != null && getCommunicationManager()?.connected == true
    }

}