package app.aaps.pump.tandem.common.comm

import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateStatusResponse
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.Profile.ProfileValue
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.pump.tandem.common.data.BasalProfileDto
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.tandem.common.defs.BolusStatus
import app.aaps.pump.tandem.common.defs.BolusType
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.connector.defs.PumpCommandType
import app.aaps.pump.common.driver.history.PumpDataConverter
import app.aaps.pump.tandem.common.data.IDPSegmentDto
import app.aaps.pump.tandem.common.data.PumpProfileDto
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryAbstractResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@SingleIn(AppScope::class)
@Inject
class TandemDataConverter(
    var aapsLogger: AAPSLogger,
    var pumpStatus: TandemPumpStatus,
    var pumpUtil: TandemPumpUtil
) : PumpDataConverter {

    companion object {
        var TAG = LTag.PUMP
    }


    fun getInsulinStatus(message: InsulinStatusResponse): DataCommandResponse<Double?> {
        return DataCommandResponse(
            PumpCommandType.GetRemainingInsulin, true, null, message.currentInsulinAmount.toDouble())
    }


    fun getBolus(message: LastBolusStatusV2Response): DataCommandResponse<BolusData?> {

        var jsonVal = pumpUtil.gson.toJson(message)
        aapsLogger.debug(TAG, "LastBolusStatusV2Response [${jsonVal}]")

        val additionalData = mutableMapOf<String,Any?>()
        additionalData["BolusSource"] = message.bolusSource
        additionalData["BolusSourceId"] = message.bolusSourceId

        val bolusStatus: BolusStatus = BolusStatus.DONE

        val bolusTypes = message.bolusType

        val bolusType: BolusType = if (bolusTypes.contains(element = BolusDeliveryHistoryLog.BolusType.LATER)) {
            BolusType.EXTENDED
        } else {
            BolusType.NORMAL
        }

        val bolusData = BolusData(
            timestamp = message.timestampInstant.toEpochMilli(),
            amountImmediateDelivered = message.deliveredVolume / 1000.0,
            amountImmediateRequested = message.requestedVolume / 1000.0,
            fullyDelivered = message.deliveredVolume==message.requestedVolume,
            bolusType = bolusType,   // we can't determine if SMB at this point
            bolusId = message.bolusId.toLong(),
            bolusStatus = bolusStatus,
            additionalData = additionalData
        )

        jsonVal = pumpUtil.gson.toJson(message)
        aapsLogger.info(TAG, "BOLUS: BolusData [${jsonVal}]")

        return DataCommandResponse(
            PumpCommandType.GetBolus, true, null, bolusData)

    }


    fun getTempBasalRate(message: TempRateResponse): DataCommandResponse<TempBasalPair?> {

        val jsonVal = pumpUtil.gson.toJson(message)

        aapsLogger.debug(TAG, "TempRateResponse [${jsonVal}]")

        val tempBasal = TempBasalPair( insulinRate = message.percentage.toDouble(),
                                       isPercent = true,
                                       durationMinutes = (message.duration/60.0).toInt(),
                                       start = message.startTimeInstant.toEpochMilli())

        tempBasal.isActive = message.active

        aapsLogger.info(TAG, "getTempBasalRate [${tempBasal}]")

        return DataCommandResponse(
            PumpCommandType.GetTemporaryBasal, true, null, if (message.active) tempBasal else null)
    }


    /**
     * The running TBR with its `tempRateId`, the same id as in `SetTempRateResponse` and the history (seen on a real
     * Mobi, 2026-12-15: 13404 in both). The duration is in seconds (1800 for 30 min), the start is pump time, as in
     * the history records.
     */
    fun getTempBasalRate(message: TempRateStatusResponse): DataCommandResponse<TempBasalPair?> {

        val tempBasal = TempBasalPair(insulinRate = message.percentage.toDouble(),
                                      isPercent = true,
                                      durationMinutes = (message.duration / 60.0).toInt(),
                                      start = message.startTimeInstant.toEpochMilli())

        tempBasal.isActive = message.active
        tempBasal.id = message.tempRateId.toLong()

        aapsLogger.info(TAG, "getTempBasalRate (status) [${tempBasal}, id=${tempBasal.id}]")

        return DataCommandResponse(
            PumpCommandType.GetTemporaryBasal, true, null, if (message.active) tempBasal else null)
    }


    fun getBasalProfileResponse(pumpProfileDto: PumpProfileDto): DataCommandResponse<BasalProfileDto?> {

        val basalArray: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                                                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                                                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

        val basalProfile: BasalProfileDto

        if (pumpProfileDto.isNewScenario) {
            basalProfile = BasalProfileDto(basalArray, "No Profile")
        } else {
            val settings: IDPSettingsResponse = pumpProfileDto.idpSettingsResponse!!
            val mapSegments: MutableMap<Int, IDPSegmentResponse> = pumpProfileDto.mapSegments
            for(time in 0..23) {
                basalArray[time] = findCorrectValueInSegments((time * 60), mapSegments.values)
            }

            basalProfile = BasalProfileDto(basalArray, settings.name)
        }

        aapsLogger.info(LTag.PUMPCOMM, "Received Basal Profile: $basalProfile")

        return DataCommandResponse(
            PumpCommandType.GetBasalProfile, true, null, basalProfile
        )
    }


    private fun findCorrectValueInSegments(targetTimeAsMinutes: Int, profileValueList : MutableCollection<IDPSegmentResponse>) : Double {
        var targetValue = 0.0
        for (profileValue in profileValueList) {
            if (profileValue.profileStartTime <= targetTimeAsMinutes) {
                targetValue = profileValue.profileBasalRate/1000.0
            }
        }

        return targetValue
    }


    fun getIDPSegmentsFromProfile(profile: Profile) : List<IDPSegmentDto> {

        val segmentList: ArrayList<IDPSegmentDto> = arrayListOf()

        val profileInsulinDuration = ((profile.iCfg?.dia ?: 5.0) * 60.0).roundToInt()  // if duration is not set (which shouldn't happen, we default to 5)

        val basVals = profile.getBasalValues()

        for ((index, basVal) in basVals.withIndex()) {
            val idp = IDPSegmentDto()

            idp.segmentIndex = index
            idp.profileStartTime = basVal.timeAsSeconds/60

            var basalValue = basVal.value
            basalValue = pumpStatus.pumpType.determineCorrectBasalSize(basalValue)

            idp.profileBasalRate = (basalValue * 1000).roundToInt()

            idp.profileTargetBG = findCorrectValueInProfile(basVal.timeAsSeconds, profile.getSingleTargetsMgdl()).roundToInt()
            idp.profileCarbRatio = (findCorrectValueInProfile(basVal.timeAsSeconds, profile.getIcsValues()) * 1000L).roundToLong()
            idp.profileISF = findCorrectValueInProfile(basVal.timeAsSeconds, profile.getIsfsMgdlValues()).roundToInt()
            idp.profileInsulinDuration = profileInsulinDuration

            segmentList.add(idp)

        }

        return segmentList
    }


    private fun findCorrectValueInProfile(targetTimeAsSeconds: Int, profileValueList : Array<ProfileValue>) : Double {
        var targetValue = 0.0
        for (profileValue in profileValueList) {
            if (profileValue.timeAsSeconds <= targetTimeAsSeconds) {
                targetValue = profileValue.value
            }
        }

        return targetValue
    }


    fun getBatteryResponse(message: CurrentBatteryAbstractResponse): DataCommandResponse<Int?> {
        return DataCommandResponse(
            PumpCommandType.GetBatteryStatus, true, null, message.currentBatteryIbc)
    }


}