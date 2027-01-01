package app.aaps.pump.tandem.common.driver.connector.helpers

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.tandem.common.comm.TandemDataConverter
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.data.IDPSegmentDto
import app.aaps.pump.tandem.common.data.PumpProfileDto
import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.StatusMessage
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RenameIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RenameIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetActiveIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse.IDPSegmentStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt

/**
 * Profile writing and reading can become little tricky, so I have added this helper class, so that we have all the methods separate
 * from all other pump methods
 */

@SingleIn(AppScope::class)
@Inject
class TandemProfileManagement(
    val aapsLogger: AAPSLogger,
    val tandemPumpUtil: TandemPumpUtil,
    val tandemPumpStatus: TandemPumpStatus,
    val tandemDataConverter: TandemDataConverter
)
{

    private var tandemPumpCommunicationManager: TandemPumpCommunicationManager? = null
    private var tandemPumpConnector: TandemPumpConnector? = null

    var pumpProfilesStatusGlobal: PumpProfilesStatus? = null

    fun setupProfileManager(tandemPumpCommunicationManager: TandemPumpCommunicationManager, tandemPumpConnector: TandemPumpConnector) {
        this.tandemPumpCommunicationManager = tandemPumpCommunicationManager
        this.tandemPumpConnector = tandemPumpConnector
    }

    fun getCommunicationManager(): TandemPumpCommunicationManager? {
        return tandemPumpCommunicationManager
    }

    fun checkResponse(responseMessage: Message?, description: String): String? {
        return tandemPumpConnector!!.checkResponse(responseMessage, description)
    }


    // CALLED FROM MAIN

    fun sendBasalProfile(profile: Profile): DataCommandResponse<Boolean?> {

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support sendBasalProfile, running open loop.")
            return DataCommandResponse(
                PumpCommandType.GetBasalProfile, false, "Running on TandemApiVersion that doesn't support sendBasalProfile, running open loop.", false)
        }

        //aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - getBasal Profile from Pump")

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


        val validateProfileSegmentsResult = validateProfileSegments(idpSegments)

        if (validateProfileSegmentsResult!=null) {
            return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                       success = false,
                                       errorDescription = "Validation of segments failed: $validateProfileSegmentsResult",
                                       value = null)
        }


        val response = writeBasalProfileInternal(idpSegments)

        if (response.isSuccess) {

            val inactiveProfileDto = getBasalProfileInternalBySlotIndex(pumpProfilesStatusGlobal?.targetSlot!!)

            val verifyInactiveProfileResult = validateInactiveProfile(dto = inactiveProfileDto, insulinDuration = idpSegments[0].profileInsulinDuration)

            aapsLogger.error(TAG, "Validation of inactive profile: ${verifyInactiveProfileResult ?: "OK"}")

            if (verifyInactiveProfileResult!=null) {
                return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                           success = false,
                                           errorDescription = "Validation of inactive profile failed: $verifyInactiveProfileResult",
                                           value = null)
            }

            val verifyBasalProfile = verifyBasalProfile(profile, inactiveProfileDto, idpSegments)

            if (!verifyBasalProfile.first) {
                return DataCommandResponse(
                    commandType = PumpCommandType.SetBasalProfile,
                    success = false,
                    errorDescription = "Verification of inactive profile failed: ${verifyBasalProfile.second}",
                    value = false
                )
            }

            val result = switchToTargetProfileAndCheck()

            if (result!=null) {
                return DataCommandResponse(
                    commandType = PumpCommandType.SetBasalProfile,
                    success = false,
                    errorDescription = "Error setting profile Active $result",
                    value = false
                )
            }

            return DataCommandResponse(
                commandType = PumpCommandType.SetBasalProfile,
                success = true,
                errorDescription = response.errorDescription,
                value = response.isSuccess
            )

        } else {

            return DataCommandResponse(
                commandType = PumpCommandType.SetBasalProfile,
                success = false,
                errorDescription = response.errorDescription,
                value = response.isSuccess
            )
        }
    }


    private fun checkIfTargetProfileSet(): Pair<Boolean,String?> {

        val profileStatus = getProfileStatus()

        if (!profileStatus.isSuccess()) {
            return Pair(false, profileStatus.errorString)
        }

        val targetIdp = this.pumpProfilesStatusGlobal?.targetIdpId
        val correctSet = profileStatus.responseMessage?.idpSlot0Id == targetIdp


        if (correctSet) {
            return Pair(true, null)
        } else {
            var foundOnSlot = -1

            logProfileStatus(profileStatus, "After Profile Change and Switch")

            val idpSlots = profileStatus.responseMessage?.idpSlotIds

            for (index in 0..5) {
                if (idpSlots?.getOrNull(index) == targetIdp) {
                    foundOnSlot = index
                    break
                }
            }

            return Pair(false, "Target IdpId is $targetIdp and it was supposed to be on Slot0 but its not (found on slot $foundOnSlot).")
        }
    }


    private fun logProfileStatus(profileStatus: PumpResponse<ProfileStatusResponse>, description: String) {

        val idpSlots = profileStatus.responseMessage?.idpSlotIds

        val stringBuilder = StringBuilder()

        stringBuilder.append("Profile Status - $description [")

        for (index in 0..5) {
            val postfix = if (index==5) "]" else ", "
            // idpSlotIds only holds numberOfProfiles entries, so an empty slot is not in the list
            stringBuilder.append("Slot$index=${idpSlots?.getOrNull(index) ?: -1}${postfix}")
        }

        aapsLogger.error(TAG, stringBuilder.toString())

    }


    private fun switchToTargetProfileAndCheck(): String? {

        val activeProfileResponse = setActiveProfile(idpId = pumpProfilesStatusGlobal?.targetIdpId!!,
                                             profileIndex = pumpProfilesStatusGlobal?.targetSlot!!)

        if (activeProfileResponse.isSuccess()) {

            aapsLogger.error(TAG, "Profile Set successfully (idpId=${pumpProfilesStatusGlobal?.targetIdpId})")

            val targetResponse = checkIfTargetProfileSet()

            if (targetResponse.first) {
                aapsLogger.error(TAG, "Profile setting was verified on pump: Profile with idpId=${pumpProfilesStatusGlobal?.targetIdpId} is set on pump.")
                return null
            } else {
                aapsLogger.error(TAG, "Profile setting was NOT verified on pump: ${targetResponse.second}.")
                return targetResponse.second
            }

        } else {
            return activeProfileResponse.errorString
        }
    }


    fun writeBasalProfileInternal(idpSegments: List<IDPSegmentDto>): DataCommandResponse<PumpProfileDto?> {

        val pumpProfileStatusError = readPumpProfilesStatusAndSetupPumpIfNeeded(idpSegments[0])

        if (pumpProfileStatusError!=null) {
            return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                       success = false,
                                       errorDescription = pumpProfileStatusError,
                                       value = null)
        }

        val pumpProfileDto = getBasalProfileInternalBySlotIndex(pumpProfilesStatusGlobal?.targetSlot!!)

        if (!pumpProfileDto.success) {
            aapsLogger.error(TAG, "getBasalProfileInternalBySlotIndex: ERROR:  NOT SUCCESS - ${pumpProfileDto.errorDescription}")

            return DataCommandResponse(PumpCommandType.SetBasalProfile, false, pumpProfileDto.errorDescription, null)
        }

        pumpProfileDto.isNewScenario = pumpProfilesStatusGlobal?.newScenario!!

        var success = false

        val targetSlotIndex = pumpProfileDto.targetProfileIndex!!

        val updateProfileSettings = updateTargetProfileSettings(pumpProfileDto, idpSegments[0].profileInsulinDuration)

        if (!updateProfileSettings.first) {
            return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                       success = false,
                                       errorDescription = "Failed to update Profile Settings: ${updateProfileSettings.second}",
                                       value = null)
        }


        if (pumpProfileDto.isNewScenario) {
            success = true
        } else {
            // delete all segments excepts first one
            if (pumpProfileDto.mapSegments.size>1) {
                for (index in (pumpProfileDto.mapSegments.size-1) downTo 1) {
                    val deleteIDPSegment = deleteIDPSegment(
                                                         idpSegment = pumpProfileDto.mapSegments[index]!!,
                                                         segmentIndex = index,
                                                         profileIndex = targetSlotIndex
                                                         )
                    if (!deleteIDPSegment.isSuccess()) {
                        return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                                   success = false,
                                                   errorDescription = "Failed to delete basal segment $index: ${deleteIDPSegment.errorString}",
                                                   value = null)
                    }
                }
            }
        }

        val idpId = pumpProfileDto.targetIdpId!!

        val segmentCount = idpSegments.size-1

        for(index in 0..segmentCount) {

            val operation = if (pumpProfileDto.isNewScenario || index>0)
                SetIDPSegmentRequest.IDPSegmentOperation.CREATE_SEGMENT
            else
                SetIDPSegmentRequest.IDPSegmentOperation.MODIFY_SEGMENT_ID

            if (pumpProfileDto.isNewScenario && index==0) {
                continue // if we have new scenario we already created 1st segment when we created profile
            }

            val response = setIDPSegment(
                idpId = idpId,
                idpSegment = idpSegments[index],
                segmentIndex = 0,
                profileIndex = targetSlotIndex,
                operation = operation
            )

            if (response.isSuccess()) {
                success = response.isSuccess()
            } else {
                return DataCommandResponse(PumpCommandType.SetBasalProfile, false, response.errorString, null)
            }

        }

        return DataCommandResponse(PumpCommandType.SetBasalProfile, success, if (success) null else "Problem setting basal profile.", pumpProfileDto)
    }


    private fun updateTargetProfileSettings(pumpProfileDto: PumpProfileDto, requiredInsulinDuration: Int): Pair<Boolean,String?> {

        if (pumpProfileDto.idpSettingsResponse?.insulinDuration != requiredInsulinDuration) {
            val response = setIDPSettings(pumpProfileDto.targetIdpId!!, pumpProfileDto.targetProfileIndex!!, requiredInsulinDuration, SetIDPSettingsRequest.ChangeType.CHANGE_INSULIN_DURATION)

            if (!response.isSuccess()) {
                return Pair(false, response.errorString)
            }
        }

        if (pumpProfileDto.idpSettingsResponse?.carbEntry != false) {
            val response = setIDPSettings(pumpProfileDto.targetIdpId!!, pumpProfileDto.targetProfileIndex!!, requiredInsulinDuration, SetIDPSettingsRequest.ChangeType.CHANGE_CARB_ENTRY)

            if (!response.isSuccess()) {
                return Pair(false, response.errorString)
            }
        }

        return Pair(true, null)

    }




    private fun validateProfileSegments(
        idpSegments: List<IDPSegmentDto>
    ): String? {

        if (idpSegments.isEmpty())
            return "Profile contains no segments"

        if (idpSegments.size > TandemPumpUtil.MAX_BOLUS_SEGMENTS)
            return "Profile contains too many segments: ${idpSegments.size}"

        if (idpSegments.first().profileStartTime != 0)
            return "First profile segment must start at midnight"

        if (idpSegments.any { it.profileStartTime !in 0..1439 })
            return "Profile contains an invalid segment start time"

        if (idpSegments.zipWithNext().any { (first, second) ->
                first.profileStartTime >= second.profileStartTime
            })
            return "Profile segments are not in strictly ascending order"

        return null
    }



    private fun getPumpProfileDto(
        profileStatus: ProfileStatusResponse,
        profileIndex: Int
    ): PumpProfileDto {

        val dto = PumpProfileDto()

        dto.profileStatusResponse = profileStatus
        dto.activeIdpId = profileStatus.idpSlot0Id
        dto.targetProfileIndex = profileIndex

        val idpId = when (profileIndex) {
            0 -> profileStatus.idpSlot0Id
            1 -> profileStatus.idpSlot1Id
            2 -> profileStatus.idpSlot2Id
            3 -> profileStatus.idpSlot3Id
            4 -> profileStatus.idpSlot4Id
            5 -> profileStatus.idpSlot5Id
            else -> {
                dto.success = false
                dto.errorDescription = "Invalid profile index: $profileIndex"
                return dto
            }
        }

        dto.targetIdpId = idpId

        aapsLogger.error(TAG, "getBasalProfileInternal: profileIndex=$profileIndex, idpId=$idpId")

        if (idpId == -1) {
            dto.isNewScenario = true
            return dto
        }

        val settings = getProfileSettings(idpId)

        if (!settings.isSuccess() || settings.responseMessage?.idpId != idpId) {
            dto.success = false
            dto.errorDescription = "Failed to retrieve settings for profile $idpId"
            return dto
        }

        dto.idpSettingsResponse = settings.responseMessage

        aapsLogger.error(TAG, "Profile settings: $settings")

        for (index in 0 until settings.responseMessage.numberOfProfileSegments) {

            val response = getCommunicationManager()
                ?.sendCommand(IDPSegmentRequest(idpId, index))

            val error = checkResponse(
                response,
                "IDPSegmentRequest [idpId=$idpId, index=$index]"
            )

            if (error != null ||
                response !is IDPSegmentResponse ||
                response.idpId != idpId ||
                response.segmentIndex != index
            ) {
                dto.success = false
                dto.errorDescription = error
                    ?: "Invalid segment response for profile $idpId, segment $index"
                return dto
            }

            dto.mapSegments[index] = response

            aapsLogger.error(TAG, "Profile segment [$index]: $response")
        }

        return dto
    }


    // private fun getBasalProfileInternal(
    //     profileStatus: ProfileStatusResponse,
    //     targetIdpId: Int,
    //     targetProfileIndex: Int
    // ): PumpProfileDto {
    //
    //     val dto = PumpProfileDto().apply {
    //         profileStatusResponse = profileStatus
    //         activeIdpId = profileStatus.idpSlot0Id
    //         this.targetIdpId = targetIdpId
    //         this.targetProfileIndex = targetProfileIndex
    //     }
    //
    //     val settings = getProfileSettings(targetIdpId)
    //
    //     if (settings == null || settings.idpId != targetIdpId) {
    //         dto.success = false
    //         dto.errorDescription =
    //             "Failed to retrieve settings for profile $targetIdpId"
    //         return dto
    //     }
    //
    //     dto.idpSettingsResponse = settings
    //
    //     aapsLogger.error(
    //         TAG,
    //         "Profile settings [id=$targetIdpId, slot=$targetProfileIndex]: $settings"
    //     )
    //
    //     for (index in 0 until settings.numberOfProfileSegments) {
    //
    //         val response = getCommunicationManager()
    //             ?.sendCommand(IDPSegmentRequest(targetIdpId, index))
    //
    //         val error = checkResponse(
    //             response,
    //             "IDPSegmentRequest [idpId=$targetIdpId, index=$index]"
    //         )
    //
    //         if (error != null ||
    //             response !is IDPSegmentResponse ||
    //             response.idpId != targetIdpId ||
    //             response.segmentIndex != index
    //         ) {
    //             dto.success = false
    //             dto.errorDescription =
    //                 error ?: "Unexpected profile segment response"
    //             return dto
    //         }
    //
    //         dto.mapSegments[index] = response
    //
    //         aapsLogger.error(
    //             TAG,
    //             "Profile segment [id=$targetIdpId, index=$index]: $response"
    //         )
    //     }
    //
    //     return dto
    // }




    private fun getProfileStatus(): PumpResponse<ProfileStatusResponse> {

        aapsLogger.error(TAG, "Get Profile Status")

        val responseMessage = getCommunicationManager()
            ?.sendCommand(ProfileStatusRequest())

        val responseText = checkResponse(
            responseMessage,
            "ProfileStatusRequest"
        )

        if (responseText != null) {
            return PumpResponse(null, responseText)
        }

        val response = responseMessage as? ProfileStatusResponse
            ?: return PumpResponse(null, "Unexpected response to ProfileStatusRequest")

        aapsLogger.error(TAG, "Get Profile Status Response: $response")

        return PumpResponse(response)
    }


    private fun getProfileSettings(idpId: Int): PumpResponse<IDPSettingsResponse> {

        val responseMessage = getCommunicationManager()?.sendCommand(IDPSettingsRequest(idpId))

        val responseText = checkResponse(
            responseMessage,
            "IDPSettingsRequest (idpId=$idpId)"
        )

        if (responseText != null) {
            return PumpResponse(null, responseText)
        }

        val response = responseMessage as? IDPSettingsResponse
            ?: return PumpResponse(null, "Unexpected response to IDPSettingsRequest")

        return PumpResponse(response)
    }

    val idpStatusId = IDPSegmentStatus.toBitmask(IDPSegmentStatus.BASAL_RATE,
                                                 IDPSegmentStatus.START_TIME,
                                                 IDPSegmentStatus.CARB_RATIO,
                                                 IDPSegmentStatus.TARGET_BG,
                                                 IDPSegmentStatus.CORRECTION_FACTOR)



    fun sendBasalProfileOld(profile: Profile): DataCommandResponse<Boolean?> {

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile")

        if (!TandemPumpApiVersion.isMobi(this.tandemPumpStatus.tandemPumpFirmware)) {
            aapsLogger.warn(LTag.PUMPCOMM, "Running on TandemApiVersion that doesn't support sendBasalProfile, running open loop.")
            return DataCommandResponse<Boolean?>(
                PumpCommandType.GetBasalProfile, false, "Running on TandemApiVersion that doesn't support sendBasalProfile, running open loop.", false)
        }

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - getBasal Profile from Pump")

        val pumpProfileDto = getActiveBasalProfile()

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
                    val deleteIDPSegment = deleteIDPSegment(pumpProfileDto.mapSegments[index]!!, index, 0)
                    if (!deleteIDPSegment.isSuccess()) {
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


    // CALLED FROM MAIN
    fun getActiveBasalProfile(): PumpProfileDto {
        return getBasalProfileInternalBySlotIndex(0)
    }




    // This method will run fully on first start (retrival of name, etc), on next start we will already have data, so we
    // just determine what is nextTarget
    fun readPumpProfilesStatusAndSetupPumpIfNeeded(zeroSegment: IDPSegmentDto): String? {

        val profileStatus = getProfileStatus()

        if (!profileStatus.isSuccess()) {
            return profileStatus.errorString
        }

        logProfileStatus(profileStatus, "Before Profile Change")

        if (pumpProfilesStatusGlobal==null) {
            // do all the work
            // build PumpProfilesStatus and read names of all existing profiles
            val pumpProfilesResult = readPumpProfiles(profileStatus.responseMessage!!)

            if (pumpProfilesResult.second!=null) {
                return pumpProfilesResult.second
            }

            val result = preparePumpProfileStatusAndSetupPump(pumpProfilesResult.first!!, zeroSegment, profileStatus.responseMessage.idpSlot0Id)

            if (result!=null) {
                return result
            }

        } else {
            // read status only and determine which is active and which needs to be set as target (the other one as one selected)
            updatePumpProfileStatus(profileStatus = profileStatus.responseMessage!!,
                                    pumpProfilesStatus = this.pumpProfilesStatusGlobal!!)
        }


        // determine names of profiles, looking for AAPS A and AAPS B. One of then needs to be active, if it's not set as next/non-active
        // (the one we will be writing to) one
        // and modify it...

        // check if AAPS A and AAPS B exist:
        // NO:
        // if AAPS A and AAPS B don't exist: -
        //   - if we have at least two profiles in pump, rename 2 profiles, and set one of them as target as targetIdpId
        //   - if we have 1 profile, rename to "AAPS A" and Create 2nd profile with name AAPS B, and set B (slot1) as targetIdpId
        //   - if we have 0 profiles: create AAPS A and AAPS B, set A as targetIdpId
        // YES:
        //   A.) One of them is active (this is normal situation), set next as the other one
        //   B.) None of them is active (shouldn't happen). set AAPS A as next
        //   C.) Multiple AAPS A and AAPS B found (shouldn't happen), delete remaining ones, keep the one is slot0


        return null
    }


    private fun preparePumpProfileStatusAndSetupPump(pumpProfiles: MutableList<PumpProfileEntry>,
                                                     zeroSegment: IDPSegmentDto,
                                                     slot0IdpId: Int): String? {

        val pumpProfilesStatus = PumpProfilesStatus()
        pumpProfilesStatus.activeIdpId = slot0IdpId

        if (pumpProfiles.isEmpty()) {

            aapsLogger.error(TAG, "No Profiles Found. Creating two profiles called $PROFILE_A_NAME and $PROFILE_B_NAME")

            // create profile A
            var result = createInitialProfile(PROFILE_A_NAME, zeroSegment)

            if (!result.isSuccess()) {
                return result.errorString
            }

            pumpProfilesStatus.aapsProfileA = PumpProfileEntry(name = PROFILE_A_NAME, idpId = result.responseMessage?.newIdpId!!)

            // create Profile B
            result = createInitialProfile(PROFILE_B_NAME, zeroSegment)

            if (!result.isSuccess()) {
                return result.errorString
            }

            pumpProfilesStatus.aapsProfileB = PumpProfileEntry(name = PROFILE_B_NAME, idpId = result.responseMessage?.newIdpId!!)

            val profileStatus = getProfileStatus()
                //?: return "Failed to retrieve profile status" // we read ids and their assignments from pump

            if (profileStatus.isSuccess()) {
                // since we created both profiles we don't care which is selected
                updatePumpProfileStatus(profileStatus = profileStatus.responseMessage!!, newScenario = true, pumpProfilesStatus)
            } else {
                return profileStatus.errorString
            }

        } else if (pumpProfiles.size==1) {

            aapsLogger.error(TAG, "1 Profile Found. Renaming 1st one into $PROFILE_A_NAME (if needed) and creating $PROFILE_B_NAME")

            // check if profile has correct name, if not rename
            if (pumpProfiles[0].name != PROFILE_A_NAME) {
                val result = renameProfile(profileName = PROFILE_A_NAME, profileEntry = pumpProfiles[0])
                if (!result.isSuccess()) {
                    return result.errorString
                }
            }

            pumpProfilesStatus.aapsProfileA = pumpProfiles[0]

            // create second profile (B)
            val result = createInitialProfile(PROFILE_B_NAME, zeroSegment)

            if (!result.isSuccess()) {
                return result.errorString
            }

            pumpProfilesStatus.aapsProfileB = PumpProfileEntry(name = PROFILE_B_NAME, idpId = result.responseMessage?.newIdpId!!)

            val profileStatusResponse = getProfileStatus()

            if (!profileStatusResponse.isSuccess()) {
                return "Failed to retrieve profile status: ${profileStatusResponse.errorString}"
            }

            updatePumpProfileStatus(profileStatus = profileStatusResponse.responseMessage!!, newScenario = true, pumpProfilesStatus = pumpProfilesStatus)

            pumpProfilesStatus.setTargetProfileB()

        } else if (pumpProfiles.size==2)  {

            aapsLogger.error(TAG, "2 Profile Found. Possibly renaming 1st one into $PROFILE_A_NAME (if needed) and 2nd into $PROFILE_B_NAME (if needed)")

            // try to find A
            val profilesA = pumpProfiles.filter { it.name == PROFILE_A_NAME }
            var isProfileAActive = false

            // if no A found or 2 A's found, same handling
            if (profilesA.isEmpty() || profilesA.size==2) {

                aapsLogger.error(TAG, "Profile A not found or multiple found")

                val profileActive = pumpProfiles.filter { it.idpId == slot0IdpId }

                // rename active to A if needed
                if (profileActive[0].name != PROFILE_A_NAME) {
                    val result = renameProfile(profileName = PROFILE_A_NAME, profileEntry = profileActive[0])

                    if (!result.isSuccess()) {
                        return result.errorString
                    }
                }

                pumpProfilesStatus.aapsProfileA = profileActive[0]

                val profileNonActive = pumpProfiles.filter { it.idpId != slot0IdpId }

                // 2nd profile, check if name wrong and rename
                if (profileNonActive[0].name != PROFILE_B_NAME) {
                    val result = renameProfile(profileName = PROFILE_B_NAME, profileEntry = profileNonActive[0])
                    if (!result.isSuccess()) {
                        return result.errorString
                    }
                }

                pumpProfilesStatus.aapsProfileB = profileNonActive[0]
                pumpProfilesStatus.setTargetProfileB()

            } else if (profilesA.size==1) {

                aapsLogger.error(TAG, "1 Profile A found")

                // we found 1 profile A
                isProfileAActive = profilesA[0].idpId == slot0IdpId
                pumpProfilesStatus.aapsProfileA = profilesA[0]

                // find 2nd profile
                val profilesB = pumpProfiles.filter { it.name != PROFILE_A_NAME }

                aapsLogger.error(TAG, "1 Profile B found, or if not 2nd profile will be renamed into it")

                // rename if needed
                if (profilesB[0].name != PROFILE_B_NAME) {
                    val result = renameProfile(profileName = PROFILE_B_NAME, profileEntry = profilesB[0])
                    if (!result.isSuccess()) {
                        return result.errorString
                    }
                }

                pumpProfilesStatus.aapsProfileB = profilesB[0]

                // we make non-active profile as target
                if (isProfileAActive) {
                    pumpProfilesStatus.setTargetProfileB()
                } else {
                    pumpProfilesStatus.setTargetProfileA()
                }
            }
        } else {

            aapsLogger.error(TAG, "Multiple profiles found.")


            val profilesA = pumpProfiles.filterTo(mutableListOf()) { it.name == PROFILE_A_NAME }
            //var isProfileAActive = false

            if (profilesA.isEmpty()) {

                aapsLogger.error(TAG, "No Profile A found")

                // no profile A found, we search for active
                val profileActive = pumpProfiles.filter { it.idpId == slot0IdpId }
                val result = renameProfile(PROFILE_A_NAME, profileActive[0])
                if (!result.isSuccess()) {
                    return result.errorString
                }

                //isProfileAActive = true
                pumpProfilesStatus.aapsProfileA = profileActive[0]

                // find all non-active ones
                val profileNonActive = pumpProfiles.filter { it.idpId != slot0IdpId }

                val profilesB = profileNonActive.filterTo(mutableListOf()) { it.name == PROFILE_B_NAME }

                if (profilesB.isEmpty()) {

                    aapsLogger.error(TAG, "No Profile B found, renaming one remaining into it")

                    val result = renameProfile(PROFILE_B_NAME, profileNonActive[0])
                    if (!result.isSuccess()) {
                        return result.errorString
                    }

                    pumpProfilesStatus.aapsProfileB = profileNonActive[0]
                    pumpProfilesStatus.setTargetProfileB()

                } else if (profilesB.size==1) {
                    aapsLogger.error(TAG, "1 Profile B found")

                    pumpProfilesStatus.aapsProfileB = profilesB[0]
                    pumpProfilesStatus.setTargetProfileB()
                } else {
                    aapsLogger.error(TAG, "Multiple Profiles B found")
                    pumpProfilesStatus.aapsProfileB = profilesB[0]
                    pumpProfilesStatus.setTargetProfileB()

                    val renameAllOthers = renameAllOthers(profilesB, pumpProfilesStatus.aapsProfileB?.idpId!!)
                    if (renameAllOthers!=null) {
                        return renameAllOthers
                    }
                }

            } else if (profilesA.size==1) {
                //isProfileAActive = profilesA[0].idpId == slot0IdpId

                aapsLogger.error(TAG, "1 Profile A found")

                pumpProfilesStatus.aapsProfileA = profilesA[0]

                val profilesB = pumpProfiles.filterTo(mutableListOf()) { it.name == PROFILE_B_NAME }

                if (profilesB.isEmpty()) {
                    aapsLogger.error(TAG, "No Profile B found")

                    val profilesNonA = pumpProfiles.filter { it.name != PROFILE_A_NAME }
                    val profileNonAActive = pumpProfiles.filter { it.name != PROFILE_A_NAME && it.idpId == slot0IdpId }
                    var bIsActive = false

                    val selectedProfile = if (profileNonAActive.isEmpty()) {
                        profilesNonA[0]
                    } else {
                        bIsActive = true
                        profileNonAActive[0]
                    }

                    val result = renameProfile(PROFILE_B_NAME, selectedProfile)
                    if (!result.isSuccess()) {
                        return result.errorString // error
                    }

                    pumpProfilesStatus.aapsProfileB = selectedProfile

                    if (bIsActive) pumpProfilesStatus.setTargetProfileA() else pumpProfilesStatus.setTargetProfileB()

                } else if (profilesB.size==1) {
                    aapsLogger.error(TAG, "1 Profile B found")
                    pumpProfilesStatus.aapsProfileB = profilesB[0]

                    val determineWhichIsActive = pumpProfilesStatus.determineWhichIsActive()

                    if (determineWhichIsActive=="B") pumpProfilesStatus.setTargetProfileA() else pumpProfilesStatus.setTargetProfileB()
                } else {
                    aapsLogger.error(TAG, "Multiple Profile B found")

                    val profileBActive = profilesB.filter { it.idpId == slot0IdpId }
                    var bIsActive = false

                    val selectedProfile = if (profileBActive.isEmpty()) {
                        profilesB[0]
                    } else {
                        bIsActive = true
                        profileBActive[0]
                    }

                    pumpProfilesStatus.aapsProfileB = selectedProfile
                    if (bIsActive) pumpProfilesStatus.setTargetProfileA() else pumpProfilesStatus.setTargetProfileB()

                    val renameAllOthers = renameAllOthers(profilesB, selectedProfile.idpId)
                    if (renameAllOthers!=null) {
                        return renameAllOthers
                    }
                }

            } else {   // more than 1 profile A

                aapsLogger.error(TAG, "Multiple Profile A found")

                val profileAActive = profilesA.filter { it.idpId == slot0IdpId }
                var aIsActive = false

                val selectedProfile = if (profileAActive.isEmpty()) {
                    profilesA[0]
                } else {
                    aIsActive = true
                    profileAActive[0]
                }

                pumpProfilesStatus.aapsProfileA = selectedProfile

                val renameAllOthers = renameAllOthers(profilesA, selectedProfile.idpId)
                if (renameAllOthers!=null) {
                    return renameAllOthers
                }

                val profilesB = pumpProfiles.filterTo(mutableListOf()) { it.name == PROFILE_B_NAME }

                if (profilesB.isEmpty()) {
                    aapsLogger.error(TAG, "Profile B not found")

                    val profilesNonA = pumpProfiles.filter { it.name != PROFILE_A_NAME }
                    val profileNonAActive = pumpProfiles.filter { it.name != PROFILE_A_NAME && it.idpId == slot0IdpId }
                    var bIsActive = false

                    val selectedProfile = if (profileNonAActive.isEmpty()) {
                        profilesNonA[0]
                    } else {
                        bIsActive = true
                        profileNonAActive[0]
                    }

                    val result = renameProfile(PROFILE_B_NAME, selectedProfile)
                    if (!result.isSuccess()) {
                        return result.errorString // error
                    }

                    pumpProfilesStatus.aapsProfileB = selectedProfile

                    if (bIsActive) pumpProfilesStatus.setTargetProfileA() else pumpProfilesStatus.setTargetProfileB()

                } else if (profilesB.size==1) {
                    aapsLogger.error(TAG, "1 Profile B found")

                    pumpProfilesStatus.aapsProfileB = profilesB[0]

                    if (aIsActive) pumpProfilesStatus.setTargetProfileB() else pumpProfilesStatus.setTargetProfileA()
                } else {
                    aapsLogger.error(TAG, "Multiple Profile B found")

                    pumpProfilesStatus.aapsProfileB = profilesB[0]
                    if (aIsActive) pumpProfilesStatus.setTargetProfileB() else pumpProfilesStatus.setTargetProfileA()

                    val renameAllOthersB = renameAllOthers(profilesB, pumpProfilesStatus.aapsProfileB?.idpId!!)
                    if (renameAllOthersB!=null) {
                        return renameAllOthersB
                    }

                }
            }
        }

        this.pumpProfilesStatusGlobal = pumpProfilesStatus

        // check if AAPS A and AAPS B exist:
        // NO:
        // if AAPS A and AAPS B don't exist: -
        //   - if we have at least two profiles in pump, rename 2 profiles, and set one of them as target as targetIdpId
        //   - if we have 1 profile, rename to "AAPS A" and Create 2nd profile with name AAPS B, and set B (slot1) as targetIdpId
        //   - if we have 0 profiles: create AAPS A and AAPS B, set A as targetIdpId
        // YES:
        //   A.) One of them is active (this is normal situation), set next as the other one
        //   B.) None of them is active (shouldn't happen). set AAPS A as next
        //   C.) Multiple AAPS A and AAPS B found (shouldn't happen), delete remaining ones, keep the one is slot0

        return null
    }


    private fun renameAllOthers(profileList: MutableList<PumpProfileEntry>, idpIdExclude: Int): String? {
        for(index in profileList.indices) {
            if (profileList[index].idpId != idpIdExclude) {
                val newName = "IdpId_${profileList[index].idpId}"
                val result = renameProfile(profileName = newName, profileEntry = profileList[index])
                if (!result.isSuccess()) {
                    return result.errorString
                }
            }
        }
        return null
    }


    private fun updatePumpProfileStatus(profileStatus: ProfileStatusResponse, newScenario: Boolean = false, pumpProfilesStatus: PumpProfilesStatus) {

        aapsLogger.error(TAG, "Before updatePumpProfileStatus: $pumpProfilesStatusGlobal")

        for (index in profileStatus.idpSlotIds.indices) {
            if (profileStatus.idpSlotIds[index]!=-1) {
                val idpId = profileStatus.idpSlotIds[index]

                if (idpId == pumpProfilesStatus.aapsProfileA!!.idpId) {
                    pumpProfilesStatus.aapsProfileA?.slot = index
                } else if (idpId == pumpProfilesStatus.aapsProfileB!!.idpId) {
                    pumpProfilesStatus.aapsProfileB?.slot = index
                }
            }
        }

        pumpProfilesStatus.activeIdpId = profileStatus.idpSlot0Id

        if (pumpProfilesStatus.aapsProfileA?.slot==0) {
            pumpProfilesStatus.setTargetProfileB()
        } else if (pumpProfilesStatus.aapsProfileB?.slot==0) {
            pumpProfilesStatus.setTargetProfileA()
        } else {
            pumpProfilesStatus.setTargetProfileA() // if none of profiles is active, then we set to A
        }

        pumpProfilesStatus.newScenario = newScenario

        aapsLogger.error(TAG, "After updatePumpProfileStatus: $pumpProfilesStatusGlobal")

    }


    private fun readPumpProfiles(profileStatus: ProfileStatusResponse): Pair<MutableList<PumpProfileEntry>?,String?> {

        val profileEntries: MutableList<PumpProfileEntry> = mutableListOf()

        for (index in profileStatus.idpSlotIds.indices) {
            if (profileStatus.idpSlotIds[index]!=-1) {
                val idpId = profileStatus.idpSlotIds[index]
                val settingResponse = getProfileSettings(idpId)

                if (settingResponse.isSuccess()) {
                    val settings = settingResponse.responseMessage!!

                    profileEntries.add(PumpProfileEntry(slot=index, idpId=idpId, name=settings.name, duration = settings.insulinDuration, carbEntry = settings.carbEntry))
                } else {
                    return Pair(null, "Couldn't read profile settings for idpId=$idpId: ${settingResponse.errorString}")
                }
            }
        }

        return Pair(profileEntries, null)
    }

    fun getBasalProfileInternalBySlotIndex(index: Int): PumpProfileDto {

        val profileStatusResponse = getProfileStatus()

        if (!profileStatusResponse.isSuccess()) {
            return PumpProfileDto().apply {
                success = false
                errorDescription = "Failed to retrieve profile status: ${profileStatusResponse.errorString}"
            }
        }

        return getPumpProfileDto(
            profileStatus = profileStatusResponse.responseMessage!!,
            profileIndex = index
        )
    }


    // fun getBasalProfileInternal_ol(): PumpProfileDto {
    //
    //     aapsLogger.info(LTag.PUMPCOMM, "getBasalProfileInternal - getBasal Profile from Pump")
    //
    //     val pumpProfileDto: PumpProfileDto = getInitialBasalProfileConfiguration()
    //
    //     if (!pumpProfileDto.success || pumpProfileDto.isNewScenario) {
    //         return pumpProfileDto
    //     }
    //
    //     val numberOfSegments = pumpProfileDto.idpSettingsResponse!!.numberOfProfileSegments
    //
    //     aapsLogger.debug(LTag.PUMPCOMM, "IDPSettings has $numberOfSegments segments.")
    //
    //     var responseMessage : Message?
    //     var responseText : String?
    //     val idpId = pumpProfileDto.activeIdpId!!
    //
    //     for (i in 0..<numberOfSegments) {
    //
    //         aapsLogger.debug(LTag.PUMPCOMM, "IDPSegmentRequest [idpId=$idpId, segmentIndex=$i]")
    //
    //         responseMessage = getCommunicationManager()
    //             ?.sendCommand(IDPSegmentRequest(idpId, i))
    //
    //         responseText = checkResponse(responseMessage, "IDPSegmentRequest [idpId=${idpId}, segmentNumber=${i}]")
    //
    //         if (responseText!=null) {
    //             pumpProfileDto.success = false
    //             pumpProfileDto.errorDescription = responseText
    //             return pumpProfileDto
    //         } else {
    //             val rspMsg = responseMessage as IDPSegmentResponse
    //             pumpProfileDto.mapSegments[i] = rspMsg
    //         }
    //     }
    //
    //     val gsonText = tandemPumpUtil.gson.toJson(pumpProfileDto)
    //
    //     aapsLogger.debug(LTag.PUMPCOMM, "PumpProfileDto: $gsonText")
    //
    //     return pumpProfileDto
    // }


    // fun getInitialBasalProfileConfiguration(): PumpProfileDto {
    //
    //     var responseMessage: Message? = getCommunicationManager()
    //         ?.sendCommand(ProfileStatusRequest())
    //
    //     var responseText = checkResponse(responseMessage, "ProfileStatusRequest")
    //
    //     val pumpProfileDto = PumpProfileDto()
    //
    //     if (responseText!=null) {
    //         pumpProfileDto.success = false
    //         pumpProfileDto.errorDescription = responseText
    //         return pumpProfileDto
    //     }
    //
    //     pumpProfileDto.profileStatusResponse = responseMessage as ProfileStatusResponse
    //
    //     val idpId = pumpProfileDto.profileStatusResponse!!.idpSlot0Id
    //
    //     pumpProfileDto.activeIdpId = idpId
    //
    //     aapsLogger.debug(TAG, "IdpId of idpSlot0Id: $idpId")
    //
    //     if (idpId==-1) {
    //         aapsLogger.info(TAG, "No profiles exists on pump, NEW scenario needs to run")
    //         pumpProfileDto.isNewScenario = true
    //         return pumpProfileDto
    //     }
    //
    //     responseMessage = getCommunicationManager()
    //         ?.sendCommand(IDPSettingsRequest(idpId))
    //
    //     responseText = checkResponse(responseMessage, "IDPSettingsRequest (idpId=${idpId}")
    //
    //     if (responseText!=null) {
    //         pumpProfileDto.success = false
    //         pumpProfileDto.errorDescription = responseText
    //         return pumpProfileDto
    //     }
    //
    //     pumpProfileDto.idpSettingsResponse = responseMessage as IDPSettingsResponse
    //
    //     return pumpProfileDto
    //
    // }


    private fun verifyBasalProfile(
        profile: Profile,
        pumpProfileDto: PumpProfileDto,
        expectedSegments: List<IDPSegmentDto>
    ): Pair<Boolean,String?> {

        if (!pumpProfileDto.success) {  // || pumpProfileDto.isNewScenario) {
            aapsLogger.error(TAG, "Profile verification: invalid DTO")
            return Pair(false, "Profile verification: invalid DTO")
        }

        val actualSegments = pumpProfileDto.mapSegments

        if (expectedSegments.size != actualSegments.size) {
            val msg = "Profile verification: segment count mismatch. " + "Expected=${expectedSegments.size}, " + "Actual=${actualSegments.size}"
            aapsLogger.error(TAG, msg)
            return Pair(false, msg)
        }

        var success = true

        val errorBuilder = StringBuilder()

        for (index in expectedSegments.indices) {

            val expected = expectedSegments[index]
            val actual = actualSegments[index]

            if (actual == null) {
                errorBuilder.append("Missing segment $index, ")
                aapsLogger.error(TAG, "Missing segment $index")
                success = false
                continue
            }

            val matches =
                expected.profileStartTime == actual.profileStartTime &&
                    expected.profileBasalRate == actual.profileBasalRate &&
                    expected.profileCarbRatio == actual.profileCarbRatio &&
                    expected.profileTargetBG == actual.profileTargetBG &&
                    expected.profileISF == actual.profileISF

            if (!matches) {
                val msg = "Profile verification: segment $index mismatch: Expected: ${tandemPumpUtil.gson.toJson(expected)}" + "Actual: ${tandemPumpUtil.gson.toJson(actual)}"
                aapsLogger.error(TAG, msg)
                errorBuilder.append(msg + ", ")
                success = false
            } else {
                aapsLogger.error(TAG, "Profile verification: segment $index OK")
            }
        }


        aapsLogger.error(TAG, "Profile verification: id=${pumpProfileDto.targetIdpId}, success=$success")

        return Pair(success, if (success) null else errorBuilder.substring(0, errorBuilder.length-2))

    }


    private fun validateInactiveProfile(
        dto: PumpProfileDto,
        insulinDuration: Int
    ): String? {

        if (!dto.success)
            return dto.errorDescription ?: "Profile retrieval failed"

        // if (dto.isNewScenario)
        //     return "Target profile does not exist"

        if (dto.profileStatusResponse==null)
            return "Profile Status Response is null"

        val currentStatus: ProfileStatusResponse = dto.profileStatusResponse!!

        val targetId = dto.targetIdpId
            ?: return "Missing target profile ID"

        val targetIndex = dto.targetProfileIndex
            ?: return "Missing target profile index"

        if (targetId < 0)
            return "Invalid target profile ID"

        if (targetIndex !in 1..5)
            return "Target profile must be inactive"

        if (targetId == currentStatus.idpSlot0Id)
            return "Target profile is currently active"

        val slotIds = listOf(
            currentStatus.idpSlot0Id,
            currentStatus.idpSlot1Id,
            currentStatus.idpSlot2Id,
            currentStatus.idpSlot3Id,
            currentStatus.idpSlot4Id,
            currentStatus.idpSlot5Id
        )

        if (slotIds[targetIndex] != targetId)
            return "Target profile slot has changed"

        val settings = dto.idpSettingsResponse
            ?: return "Missing profile settings"

        if (settings.idpId != targetId)
            return "Profile settings ID mismatch"

        val segmentCount = settings.numberOfProfileSegments

        if (segmentCount !in 1..TandemPumpUtil.MAX_BOLUS_SEGMENTS)
            return "Invalid existing segment count: $segmentCount"

        if (dto.mapSegments.size != segmentCount)
            return "Incomplete profile segment retrieval"

        for (index in 0 until segmentCount) {
            val segment = dto.mapSegments[index]
                ?: return "Missing segment $index"

            if (segment.idpId != targetId ||
                segment.segmentIndex != index
            ) {
                return "Invalid segment $index"
            }
        }

        if (settings.insulinDuration != insulinDuration) {
            return "Insulin duration is wrong (expected=${insulinDuration}, current=${dto.idpSettingsResponse?.insulinDuration})"
        }

        if (settings.carbEntry==true) {
            return "CarbEntry needs to be false"
        }

        aapsLogger.error(
            TAG,
            "Inactive profile validated: id=$targetId, " +
                "slot=$targetIndex, segments=$segmentCount"
        )

        return null
    }


    // ------------------------------------------------------------------
    // PUMP HELPER METHODS
    // ------------------------------------------------------------------

    private fun renameProfile(profileName: String, profileEntry: PumpProfileEntry): PumpResponseStatus<RenameIDPResponse> {

        val renameIDPRequest = RenameIDPRequest(profileEntry.idpId, profileEntry.slot, profileName)

        val responseMessage = getCommunicationManager()?.sendCommand(renameIDPRequest)

        val responseText = checkResponse(responseMessage, "preparePump - RenameIDPRequest [name=$profileName,idpId=${profileEntry.idpId},index=${profileEntry.slot}]")

        if (responseText!=null || responseMessage == null) {
            aapsLogger.error(LTag.PUMPCOMM, "RenameIDPRequest [name=$profileName,name=$profileName,idpId=${profileEntry.idpId},index=${profileEntry.slot}] ERROR: $responseText")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? RenameIDPResponse
            ?: return PumpResponseStatus(null, "Unexpected response to RenameIDPRequest")

        profileEntry.name = profileName

        return PumpResponseStatus(response, null)

    }


    private fun setActiveProfile(idpId: Int, profileIndex: Int): PumpResponseStatus<SetActiveIDPResponse> {

        val activeIDPRequest = SetActiveIDPRequest(idpId, profileIndex)

        val responseMessage = getCommunicationManager()?.sendCommand(activeIDPRequest)

        val responseText = checkResponse(responseMessage, "SetActiveIDPRequest [idpId=${idpId}, profileIndex=${profileIndex}]")

        if (responseText!=null || responseMessage == null) {
            aapsLogger.error(LTag.PUMPCOMM, "SetActiveIDPRequest [idpId=${idpId}, profileIndex=${profileIndex}] ERROR: $responseText")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? SetActiveIDPResponse
            ?: return PumpResponseStatus(null, "Unexpected response to SetActiveIDPRequest")

        return PumpResponseStatus(response, null)

    }


    private fun setIDPSettings(idpId: Int, profileIndex: Int, duration: Int, changeType: SetIDPSettingsRequest.ChangeType): PumpResponseStatus<SetIDPSettingsResponse> {

        val setIDPSettingsRequest = SetIDPSettingsRequest(idpId, profileIndex, duration, 0, changeType)

        val responseMessage = getCommunicationManager()?.sendCommand(setIDPSettingsRequest)

        val responseText = checkResponse(responseMessage, "SetIDPSettingsRequest [idpId=${idpId}, profileIndex=${profileIndex}]")

        if (responseText!=null || responseMessage == null) {
            aapsLogger.error(LTag.PUMPCOMM, "SetIDPSettingsRequest [idpId=${idpId}, profileIndex=${profileIndex}] ERROR: $responseText")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? SetIDPSettingsResponse
            ?: return PumpResponseStatus(null, "Unexpected response to SetIDPSettingsRequest")

        return PumpResponseStatus(response, null)

    }


    private fun deleteIDPSegment(idpSegment: IDPSegmentResponse, segmentIndex: Int, profileIndex: Int): PumpResponseStatus<SetIDPSegmentResponse> {

        val setSegment = SetIDPSegmentRequest(idpSegment.idpId, profileIndex, segmentIndex, SetIDPSegmentRequest.IDPSegmentOperation.DELETE_SEGMENT_ID,
                                              idpSegment.profileStartTime, idpSegment.profileBasalRate,
                                              idpSegment.profileCarbRatio, idpSegment.profileTargetBG, idpSegment.profileISF,
                                              idpStatusId)

        val responseMessage = getCommunicationManager()?.sendCommand(setSegment) //as SetIDPSegmentResponse?

        val responseText = checkResponse(responseMessage, "SetIDPSegmentRequest(DELETE) [idpId=${idpSegment.idpId},segmentIndex=$segmentIndex]")

        if (responseText!=null) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest: ERROR: $responseText - SetIDPSegmentRequest [segmentIndex=${segmentIndex},operation=DELETE_SEGMENT_ID]")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? SetIDPSegmentResponse
            ?: return PumpResponseStatus(null, "Unexpected response to SetIDPSegmentRequest[DELETE_SEGMENT_ID]")

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[segmentIndex=$segmentIndex,op=DELETE_SEGMENT_ID] Status: success=${response.isStatusOK}")

        return PumpResponseStatus(response, null)

    }


    private fun setIDPSegment(idpId: Int, idpSegment: IDPSegmentDto, segmentIndex: Int, profileIndex: Int, operation: SetIDPSegmentRequest.IDPSegmentOperation): PumpResponseStatus<SetIDPSegmentResponse> {

        val setSegment = SetIDPSegmentRequest(idpId, profileIndex, segmentIndex, operation,
                                              idpSegment.profileStartTime, idpSegment.profileBasalRate,
                                              idpSegment.profileCarbRatio, idpSegment.profileTargetBG, idpSegment.profileISF,
                                              idpStatusId)

        val responseMessage = getCommunicationManager()?.sendCommand(setSegment) //as SetIDPSegmentResponse?

        val responseText = checkResponse(responseMessage, "SetIDPSegmentRequest [idpId=${idpId},segmentIndex=$segmentIndex,operation=$operation]")

        if (responseText!=null) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest: ERROR: $responseText - SetIDPSegmentRequest [segmentIndex=${segmentIndex},operation=$operation]")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? SetIDPSegmentResponse
            ?: return PumpResponseStatus(null, "Unexpected response to SetIDPSegmentRequest[$operation]")

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[segmentIndex=$segmentIndex,op=$operation] Status: success=${response.isStatusOK}")

        return PumpResponseStatus(response, null)

    }


    private fun createInitialProfile(profileName: String, zeroSegment: IDPSegmentDto): PumpResponseStatus<CreateIDPResponse> {
        val createIDPRequest = CreateIDPRequest(profileName,
                                                zeroSegment.profileCarbRatio.toInt(),
                                                zeroSegment.profileBasalRate,
                                                zeroSegment.profileTargetBG,
                                                zeroSegment.profileISF,
                                                zeroSegment.profileInsulinDuration,
                                                0)

        val responseMessage = getCommunicationManager()?.sendCommand(createIDPRequest)

        val responseText = checkResponse(responseMessage, "preparePump - CreateIDPRequest - $profileName")

        if (responseText!=null || responseMessage == null) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile: ERROR:  $responseText    CreateIDPRequest - $profileName")
            return PumpResponseStatus(null, responseText)
        }

        val response = responseMessage as? CreateIDPResponse
            ?: return PumpResponseStatus(null, "Unexpected response to CreateIDPRequest")

        return PumpResponseStatus(response, null)
    }

    // ------------------------------------------------------------------
    // DATA CLASSES
    // ------------------------------------------------------------------

    data class PumpProfileEntry(var name: String = "Unknown",
                                var idpId: Int = -1,
                                var slot: Int = -1,
                                var duration: Int = -1,
                                var carbEntry: Boolean = false
    )


    data class PumpResponse<T : Message>(
        val responseMessage: T?,
        val errorString: String? = null
    ) {
        fun isSuccess(): Boolean = errorString == null && responseMessage != null
    }


    data class PumpResponseStatus<T : StatusMessage>(
        val responseMessage: T?,
        val errorString: String? = null
    ) {
        fun isSuccess(): Boolean = errorString == null && responseMessage != null && responseMessage.isStatusOK
    }


    data class PumpProfilesStatus(
        var aapsProfileA: PumpProfileEntry? = null,
        var aapsProfileB: PumpProfileEntry? = null,
        var targetSlot: Int? = null,
        var targetIdpId: Int? = null,
        var activeIdpId: Int? = null,
        var newScenario: Boolean = false
    ) {
        fun setTargetProfileA() {
            targetSlot = aapsProfileA?.slot
            targetIdpId = aapsProfileA?.idpId
        }
        fun setTargetProfileB() {
            targetSlot = aapsProfileB?.slot
            targetIdpId = aapsProfileB?.idpId
        }
        fun determineWhichIsActive(): String? {
            return when(activeIdpId) {
                null -> {
                    null
                }

                else -> {
                    if (aapsProfileA?.idpId == activeIdpId) {
                        "A"
                    } else if (aapsProfileB?.idpId == activeIdpId) {
                        "B"
                    } else {
                        "None"
                    }
                }
            }
        }
    }


    companion object {
        private var TAG = LTag.PUMPCOMM

        const val PROFILE_A_NAME = "AAPS A"
        const val PROFILE_B_NAME = "AAPS B"
    }





    /*
sendBasalProfile(profile)
    getProfileStatus()
    getBasalProfileInternal(profileStatus, 1)
    validateInactiveProfile()

    writeBasalProfileInternal()
        Validate requested segments
        Delete existing segments in reverse order (except segment 0)
        Modify segment 0
        Create remaining segments
        Stop immediately on any failure

    getProfileStatus()
    Verify active profile has not changed
    Read back target profile
    Compare requested and returned segments
    Log test result
    */




}