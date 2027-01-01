package app.aaps.pump.tandem.common.driver.connector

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
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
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
            return DataCommandResponse<Boolean?>(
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


        val response = writeBasalProfileInternal(idpSegments, profile)

        if (response.isSuccess) {


            // TODO REMOVE - START retrieve profile again (FOR TESTING ONLY)
            val inactiveProfileDto = getBasalProfileInternalBySlotIndex(1)

            val verifyInactiveProfileResult = validateInactiveProfile(dto = inactiveProfileDto)

            aapsLogger.error(TAG, "Validation of inactive profile: ${verifyInactiveProfileResult ?: "OK"}")

            if (verifyInactiveProfileResult!=null) {
                return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                           success = false,
                                           errorDescription = "Validation of inactive profile failed: $verifyInactiveProfileResult",
                                           value = null)
            }
            // TODO REMOVE -- END


            // TODO switch profile

            // TODO switch checked



            //aapsLogger.error("New Profile on Slot 1 validated: ${verifyBasalProfile}" )

        }


        return DataCommandResponse(commandType = PumpCommandType.SetBasalProfile,
                                          success = false /*response.isSuccess*/,   // for testing
                                          errorDescription = response.errorDescription,
                                          value = response.isSuccess)
    }




    fun writeBasalProfileInternal(idpSegments: List<IDPSegmentDto>, profile: Profile): DataCommandResponse<PumpProfileDto?> {

        val pumpProfileDto = getBasalProfileInternalBySlotIndex(1)

        if (!pumpProfileDto.success) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile: ERROR:  NOT SUCCESS - ${pumpProfileDto.errorDescription}")

            return DataCommandResponse(PumpCommandType.SetBasalProfile, false, pumpProfileDto.errorDescription, null)
        }


        var responseText : String?
        var success = false

        val targetSlotIndex = pumpProfileDto.targetProfileIndex!!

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

                return DataCommandResponse(PumpCommandType.SetBasalProfile, false, responseText, pumpProfileDto)
            }

            pumpProfileDto.targetIdpId = responseMessage.newIdpId

            success = responseMessage.isStatusOK

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - Create Initial IDP - Status: success=$success")

        } else {
            // delete all segments excepts first one
            if (pumpProfileDto.mapSegments.size>1) {
                for (index in (pumpProfileDto.mapSegments.size-1) downTo 1) {
                    val deleteIDPSegment = deleteIDPSegment(pumpProfileDto.mapSegments[index]!!, segmentIndex = index, profileIndex = targetSlotIndex)
                    if (!deleteIDPSegment) {
                        return DataCommandResponse(PumpCommandType.SetBasalProfile, false, "Failed to delete basal segment $index", pumpProfileDto)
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

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest [index=${index},operation=${operation}]")

            val setSegment = SetIDPSegmentRequest(idpId, targetSlotIndex, 0, operation,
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

                return DataCommandResponse(PumpCommandType.SetBasalProfile, false, responseText, pumpProfileDto)
            }

            success = responseMessage.isStatusOK

            aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[index=${index},operation=$operation] Status: success=$success")

        }

        return DataCommandResponse(PumpCommandType.SetBasalProfile, success, if (success) null else "Problem setting basal profile.", pumpProfileDto)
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


    // fun sendBasalProfile_uuuuu(profile: Profile): DataCommandResponse<Boolean?> {
    //
    //     aapsLogger.error(TAG, "sendBasalProfile - Profile discovery test")
    //
    //     val profileStatus = getProfileStatus()
    //         ?: return DataCommandResponse(
    //             PumpCommandType.SetBasalProfile,
    //             false,
    //             "Failed to retrieve profile status",
    //             false
    //         )
    //
    //     val targetProfile = getBasalProfileInternal(
    //         profileStatus = profileStatus,
    //         profileIndex = 1
    //     )
    //
    //     aapsLogger.error(
    //         TAG,
    //         "Target profile: ${tandemPumpUtil.gson.toJson(targetProfile)}"
    //     )
    //
    //     return DataCommandResponse(
    //         PumpCommandType.SetBasalProfile,
    //         false,
    //         targetProfile.errorDescription
    //             ?: "Profile discovery test only - no profile written",
    //         false
    //     )
    // }


    // fun sendBasalProfileTEST1(profile: Profile): DataCommandResponse<Boolean?> {
    //
    //     aapsLogger.error(TAG, "sendBasalProfile - Profile discovery test")
    //
    //     val profileStatus = getProfileStatus()
    //         ?: return DataCommandResponse(
    //             PumpCommandType.SetBasalProfile,
    //             false,
    //             "Failed to retrieve profile status",
    //             false
    //         )
    //
    //     val activeIdpId = profileStatus.idpSlot0Id
    //     val inactiveIdpId = profileStatus.idpSlot1Id
    //
    //     aapsLogger.error(TAG, "ProfileStatusResponse: $profileStatus")
    //     aapsLogger.error(TAG, "Active profile ID: $activeIdpId")
    //     aapsLogger.error(TAG, "Inactive profile ID: $inactiveIdpId")
    //
    //     if (activeIdpId != -1) {
    //         val activeSettings = getProfileSettings(activeIdpId)
    //
    //         aapsLogger.error(
    //             TAG,
    //             "Active profile settings: $activeSettings"
    //         )
    //     }
    //
    //     if (inactiveIdpId != -1) {
    //         val inactiveSettings = getProfileSettings(inactiveIdpId)
    //
    //         aapsLogger.error(
    //             TAG,
    //             "Inactive profile settings: $inactiveSettings"
    //         )
    //
    //         if (inactiveSettings != null) {
    //             val numberOfSegments = inactiveSettings.numberOfProfileSegments
    //
    //             for (index in 0 until numberOfSegments) {
    //                 val response = getCommunicationManager()
    //                     ?.sendCommand(IDPSegmentRequest(inactiveIdpId, index))
    //
    //                 val error = checkResponse(
    //                     response,
    //                     "IDPSegmentRequest [idpId=$inactiveIdpId, index=$index]"
    //                 )
    //
    //                 if (error != null || response !is IDPSegmentResponse) {
    //                     return DataCommandResponse(
    //                         PumpCommandType.SetBasalProfile,
    //                         false,
    //                         error ?: "Unexpected segment response",
    //                         false
    //                     )
    //                 }
    //
    //                 aapsLogger.error(
    //                     TAG,
    //                     "Inactive profile segment [$index]: $response"
    //                 )
    //             }
    //         }
    //     }
    //
    //     return DataCommandResponse(
    //         PumpCommandType.SetBasalProfile,
    //         false,
    //         "Profile discovery test only - no profile written",
    //         false
    //     )
    // }


    private fun getBasalProfileInternal(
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

        aapsLogger.error(
            TAG,
            "getBasalProfileInternal: profileIndex=$profileIndex, idpId=$idpId"
        )

        if (idpId == -1) {
            dto.isNewScenario = true
            return dto
        }

        val settings = getProfileSettings(idpId)

        if (settings == null || settings.idpId != idpId) {
            dto.success = false
            dto.errorDescription = "Failed to retrieve settings for profile $idpId"
            return dto
        }

        dto.idpSettingsResponse = settings

        aapsLogger.error(TAG, "Profile settings: $settings")

        for (index in 0 until settings.numberOfProfileSegments) {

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


    private fun getProfileStatus(): ProfileStatusResponse? {

        val responseMessage = getCommunicationManager()
            ?.sendCommand(ProfileStatusRequest())

        val responseText = checkResponse(
            responseMessage,
            "ProfileStatusRequest"
        )

        if (responseText != null) {
            return null
        }

        return responseMessage as? ProfileStatusResponse
    }


    private fun getProfileSettings(idpId: Int): IDPSettingsResponse? {

        val responseMessage = getCommunicationManager()?.sendCommand(IDPSettingsRequest(idpId))

        val responseText = checkResponse(
            responseMessage,
            "IDPSettingsRequest (idpId=$idpId)"
        )

        if (responseText != null) {
            return null
        }

        return responseMessage as? IDPSettingsResponse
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
                    val deleteIDPSegment = deleteIDPSegment(pumpProfileDto.mapSegments[index]!!, index, 0)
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


    // CALLED FROM MAIN
    fun getBasalProfileInternal(): PumpProfileDto {

        return getBasalProfileInternalBySlotIndex(0)
    }

    data class PumpProfilesStatus(
        var aapsProfileAIdpId: Int?,
        var aapsProfileBIdpId: Int?
    ) {




    }

    var pumpProfilesStatus: PumpProfilesStatus? = null

    // This method will run fully on first start (retrival of name, etc), on next start we will already have data, so we
    // just determine what is nextTarget
    fun createAAPSProfilesSetupIfNeeded() {

        if (pumpProfilesStatus==null) {
            // do all the work
        } else {
            // read status only and determine which is active
        }


        // determine names of profiles, looking for AAPS A and AAPS B. One of then needs to be active, if it's not set as next/non-active
        // (the one we will be writing to) one
        // and modify it...

        // check if AAPS A and AAPS B exist:
        // NO:
        // if AAPS A and AAPS B don't exist: -
        //   - if we have at least two profiles in pump, rename slot0 and slot1 both of them and set B (slot1) as next
        //   - if we have 1 profile, rename to "AAPS A" and Create 2nd profile with name AAPS B, and set B (slot1) as next
        //   - if we have 0 profiles: create AAPS A and AAPS B, set A as next
        // YES:
        //   A.) One of them is active (this is normal situation), set next as the other one
        //   B.) None of them is active (shouldn't happen). set AAPS A as next
        //   C.) Multiple AAPS A and AAPS B found (shouldn't happen), delete remaining ones, keep the one is slot0



    }


    fun getBasalProfileInternalBySlotIndex(index: Int): PumpProfileDto {

        val profileStatus = getProfileStatus()
            ?: return PumpProfileDto().apply {
                success = false
                errorDescription = "Failed to retrieve profile status"
            }

        return getBasalProfileInternal(
            profileStatus = profileStatus,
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
    ): Boolean {

        if (!pumpProfileDto.success) {  // || pumpProfileDto.isNewScenario) {
            aapsLogger.error(TAG, "Profile verification: invalid DTO")
            return false
        }

        // val expectedSegments = tandemDataConverter
        //     .getIDPSegmentsFromProfile(profile)

        val actualSegments = pumpProfileDto.mapSegments

        if (expectedSegments.size != actualSegments.size) {
            aapsLogger.error(
                TAG,
                "Profile verification: segment count mismatch. " +
                    "Expected=${expectedSegments.size}, " +
                    "actual=${actualSegments.size}"
            )
            return false
        }

        var success = true

        for (index in expectedSegments.indices) {

            val expected = expectedSegments[index]
            val actual = actualSegments[index]

            if (actual == null) {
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
                aapsLogger.error(
                    TAG,
                    "Profile verification: segment $index mismatch"
                )

                aapsLogger.error(
                    TAG,
                    "Expected: ${tandemPumpUtil.gson.toJson(expected)}"
                )

                aapsLogger.error(
                    TAG,
                    "Actual: ${tandemPumpUtil.gson.toJson(actual)}"
                )

                success = false
            } else {
                aapsLogger.error(
                    TAG,
                    "Profile verification: segment $index OK"
                )
            }
        }

        aapsLogger.error(
            TAG,
            "Profile verification: id=${pumpProfileDto.targetIdpId}, " +
                "success=$success"
        )

        return success
    }


    // private enum class SegmentOperation {
    //     DELETE,
    //     MODIFY,
    //     CREATE
    // }
    //
    // private data class SegmentOperationPlan(
    //     val operation: SegmentOperation,
    //     val segmentIndex: Int
    // )
    //
    // private fun buildSegmentOperationPlan(
    //     existingSegmentCount: Int,
    //     newSegmentCount: Int
    // ): List<SegmentOperationPlan> {
    //
    //     require(existingSegmentCount in 1..TandemPumpUtil.MAX_BOLUS_SEGMENTS)
    //     require(newSegmentCount in 1..TandemPumpUtil.MAX_BOLUS_SEGMENTS)
    //
    //     return buildList {
    //
    //         for (index in existingSegmentCount - 1 downTo 1) {
    //             add(SegmentOperationPlan(SegmentOperation.DELETE, index))
    //         }
    //
    //         add(SegmentOperationPlan(SegmentOperation.MODIFY, 0))
    //
    //         for (index in 1 until newSegmentCount) {
    //             add(SegmentOperationPlan(SegmentOperation.CREATE, index))
    //         }
    //     }
    // }


    private fun validateInactiveProfile(
        dto: PumpProfileDto //,
        //currentStatus: ProfileStatusResponse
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

        aapsLogger.error(
            TAG,
            "Inactive profile validated: id=$targetId, " +
                "slot=$targetIndex, segments=$segmentCount"
        )

        return null
    }


    private fun deleteIDPSegment(idpSegment: IDPSegmentResponse, segmentIndex: Int, profileIndex: Int): Boolean {

        val setSegment = SetIDPSegmentRequest(idpSegment.idpId, profileIndex, segmentIndex, SetIDPSegmentRequest.IDPSegmentOperation.DELETE_SEGMENT_ID,
                                              idpSegment.profileStartTime, idpSegment.profileBasalRate,
                                              idpSegment.profileCarbRatio, idpSegment.profileTargetBG, idpSegment.profileISF,
                                              idpStatusId)

        val responseMessage = getCommunicationManager()?.sendCommand(setSegment) as SetIDPSegmentResponse?

        val responseText = checkResponse(responseMessage, "SetIDPSegmentRequest [idpId=${idpSegment.idpId},segmentIndex=$segmentIndex]")

        if (responseText!=null) {
            aapsLogger.error(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest: ERROR: $responseText - SetIDPSegmentRequest [segmentIndex=${segmentIndex},operation=DELETE_SEGMENT_ID]")
            return false
        }

        val success = responseMessage?.isStatusOK == true

        aapsLogger.info(LTag.PUMPCOMM, "sendBasalProfile - SetIDPSegmentRequest[segmentIndex=$segmentIndex,op=DELETE_SEGMENT_ID] Status: success=$success")

        return success
    }


    companion object {
        private var TAG = LTag.PUMPCOMM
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