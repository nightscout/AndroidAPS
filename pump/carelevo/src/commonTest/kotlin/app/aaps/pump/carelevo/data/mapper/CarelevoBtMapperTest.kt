package app.aaps.pump.carelevo.data.mapper

import app.aaps.pump.carelevo.data.model.ble.ProtocolAdditionalBasalInfusionChangeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAdditionalBasalProgramSetRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAdditionalPrimingRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAlertMsgRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAppAuthAckRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAppAuthKeyAckRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolAppStatusRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBasalInfusionChangeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBasalInfusionResumeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBasalInfusionStartRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBasalProgramSetRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBolusInfusionCancelRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolBuzzUsageChangeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolCannulaInsertionAckRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolCannulaInsertionStatusRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolExtendBolusDelayRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolExtendBolusInfusionCancelRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolExtendBolusInfusionRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolImmeBolusInfusionRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolInfusionStatusInquiryRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolInfusionThresholdRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolMsgSolutionRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolNoticeMsgRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolNoticeThresholdRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchAddressRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchAlertAlarmSetRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchBuzzInspectionRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchDiscardRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchExpiryExtendRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchInformationInquiryDetailRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchInformationInquiryRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchInitRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchOperationDataRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchRecoveryRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPatchThresholdSetRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPumpResumeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPumpStopRptModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolPumpStopRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolSafetyCheckRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolSetTimeRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolTempBasalInfusionCancelRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolTempBasalInfusionRspModel
import app.aaps.pump.carelevo.data.model.ble.ProtocolWarningMsgRptModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Exhaustive field-mapping tests for every [transformToDomainModel] extension in CarelevoBtMapper.
 *
 * Each protocol model is fed with intentionally distinct field values so that a wrong-field wiring
 * (e.g. mapping `insulinRemains` onto the wrong target property) fails loudly rather than passing on
 * a coincidental match.
 */
internal class CarelevoBtMapperTest {

    @Test
    fun `ProtocolSetTimeRspModel maps timestamp command result`() {
        val out = ProtocolSetTimeRspModel(timestamp = 111L, command = 1, result = 7).transformToDomainModel()
        assertEquals(111L, out.timestamp)
        assertEquals(1, out.command)
        assertEquals(7, out.result)
    }

    @Test
    fun `ProtocolSafetyCheckRspModel maps insulinVolume to volume and duration`() {
        val out = ProtocolSafetyCheckRspModel(timestamp = 222L, command = 2, result = 0, insulinVolume = 300, durationSeconds = 45).transformToDomainModel()
        assertEquals(222L, out.timestamp)
        assertEquals(2, out.command)
        assertEquals(0, out.result)
        assertEquals(300, out.volume)
        assertEquals(45, out.durationSeconds)
    }

    @Test
    fun `ProtocolAdditionalPrimingRspModel maps timestamp command result`() {
        val out = ProtocolAdditionalPrimingRspModel(timestamp = 333L, command = 3, result = 1).transformToDomainModel()
        assertEquals(333L, out.timestamp)
        assertEquals(3, out.command)
        assertEquals(1, out.result)
    }

    @Test
    fun `ProtocolPatchAlertAlarmSetRspModel maps to SetAlertAlarmModelResponse`() {
        val out = ProtocolPatchAlertAlarmSetRspModel(timestamp = 444L, command = 4, result = 2).transformToDomainModel()
        assertEquals(444L, out.timestamp)
        assertEquals(4, out.command)
        assertEquals(2, out.result)
    }

    @Test
    fun `ProtocolNoticeThresholdRspModel maps result and type`() {
        val out = ProtocolNoticeThresholdRspModel(timestamp = 555L, command = 5, result = 0, type = 9).transformToDomainModel()
        assertEquals(555L, out.timestamp)
        assertEquals(5, out.command)
        assertEquals(0, out.result)
        assertEquals(9, out.type)
    }

    @Test
    fun `ProtocolInfusionThresholdRspModel maps type and result`() {
        val out = ProtocolInfusionThresholdRspModel(timestamp = 666L, command = 6, type = 8, result = 3).transformToDomainModel()
        assertEquals(666L, out.timestamp)
        assertEquals(6, out.command)
        assertEquals(8, out.type)
        assertEquals(3, out.result)
    }

    @Test
    fun `ProtocolBuzzUsageChangeRspModel maps to SetBuzzModeResponse`() {
        val out = ProtocolBuzzUsageChangeRspModel(timestamp = 777L, command = 7, result = 1).transformToDomainModel()
        assertEquals(777L, out.timestamp)
        assertEquals(7, out.command)
        assertEquals(1, out.result)
    }

    @Test
    fun `ProtocolCannulaInsertionStatusRspModel maps to CannulaInsertionResponse`() {
        val out = ProtocolCannulaInsertionStatusRspModel(timestamp = 888L, command = 8, result = 4).transformToDomainModel()
        assertEquals(888L, out.timestamp)
        assertEquals(8, out.command)
        assertEquals(4, out.result)
    }

    @Test
    fun `ProtocolCannulaInsertionAckRspModel maps to CannulaInsertionAckResponse`() {
        val out = ProtocolCannulaInsertionAckRspModel(timestamp = 999L, command = 9, result = 5).transformToDomainModel()
        assertEquals(999L, out.timestamp)
        assertEquals(9, out.command)
        assertEquals(5, out.result)
    }

    @Test
    fun `ProtocolPatchThresholdSetRspModel maps to ThresholdSetResponse`() {
        val out = ProtocolPatchThresholdSetRspModel(timestamp = 1010L, command = 10, result = 6).transformToDomainModel()
        assertEquals(1010L, out.timestamp)
        assertEquals(10, out.command)
        assertEquals(6, out.result)
    }

    @Test
    fun `ProtocolPatchExpiryExtendRspModel maps to SetExpiryExtendResponse`() {
        val out = ProtocolPatchExpiryExtendRspModel(timestamp = 1111L, command = 11, result = 7).transformToDomainModel()
        assertEquals(1111L, out.timestamp)
        assertEquals(11, out.command)
        assertEquals(7, out.result)
    }

    @Test
    fun `ProtocolPatchInformationInquiryRptModel maps serialNum`() {
        val out = ProtocolPatchInformationInquiryRptModel(timestamp = 1212L, command = 12, result = 0, serialNum = "SN-12345").transformToDomainModel()
        assertEquals(1212L, out.timestamp)
        assertEquals(12, out.command)
        assertEquals(0, out.result)
        assertEquals("SN-12345", out.serialNum)
    }

    @Test
    fun `ProtocolPatchInformationInquiryDetailRptModel maps firmVersion bootDateTime modelName`() {
        val out = ProtocolPatchInformationInquiryDetailRptModel(
            timestamp = 1313L, command = 13, result = 1, firmVersion = "1.2.3", bootDateTime = "2026-07-16T00:00", modelName = "CLV-1"
        ).transformToDomainModel()
        assertEquals(1313L, out.timestamp)
        assertEquals(13, out.command)
        assertEquals(1, out.result)
        assertEquals("1.2.3", out.firmVersion)
        assertEquals("2026-07-16T00:00", out.bootDateTime)
        assertEquals("CLV-1", out.modelName)
    }

    @Test
    fun `ProtocolAppStatusRspModel maps status`() {
        val out = ProtocolAppStatusRspModel(timestamp = 1414L, command = 14, status = 2).transformToDomainModel()
        assertEquals(1414L, out.timestamp)
        assertEquals(14, out.command)
        assertEquals(2, out.status)
    }

    @Test
    fun `ProtocolInfusionStatusInquiryRptModel maps all fields including renamed running and set minutes`() {
        val out = ProtocolInfusionStatusInquiryRptModel(
            timestamp = 1515L,
            command = 15,
            subId = 3,
            patchRunningTime = 720,
            insulinRemains = 120.5,
            infusedTotalBasalAmount = 30.25,
            infusedTotalBolusAmount = 12.75,
            pumpState = 4,
            mode = 5,
            infusedSetMin = 60,
            currentInfusedProgramVolume = 2.5,
            realInfusedTime = 55
        ).transformToDomainModel()
        assertEquals(1515L, out.timestamp)
        assertEquals(15, out.command)
        assertEquals(3, out.subId)
        assertEquals(720, out.runningMinutes)
        assertEquals(120.5, out.remains)
        assertEquals(30.25, out.infusedTotalBasalAmount)
        assertEquals(12.75, out.infusedTotalBolusAmount)
        assertEquals(4, out.pumpState)
        assertEquals(5, out.mode)
        assertEquals(60, out.infusedSetMinutes)
        assertEquals(2.5, out.currentInfusedProgramVolume)
        assertEquals(55, out.realInfusedTime)
    }

    @Test
    fun `ProtocolPumpStopRspModel maps to StopPumpResponse`() {
        val out = ProtocolPumpStopRspModel(timestamp = 1616L, command = 16, result = 8).transformToDomainModel()
        assertEquals(1616L, out.timestamp)
        assertEquals(16, out.command)
        assertEquals(8, out.result)
    }

    @Test
    fun `ProtocolPumpStopRptModel maps subId to causeId and volumes and temperature`() {
        val out = ProtocolPumpStopRptModel(
            timestamp = 1717L,
            command = 17,
            result = 0,
            cause = 99,
            mode = 6,
            subId = 42,
            completedBolusInfusionVolume = 3.5,
            unInfusedExtendBolusVolume = 1.25,
            temperature = 37
        ).transformToDomainModel()
        assertEquals(1717L, out.timestamp)
        assertEquals(17, out.command)
        assertEquals(0, out.result)
        assertEquals(6, out.mode)
        assertEquals(42, out.causeId)
        assertEquals(3.5, out.infusedBolusAmount)
        assertEquals(1.25, out.unInfusedExtendBolusAmount)
        assertEquals(37, out.temperature)
    }

    @Test
    fun `ProtocolPumpResumeRspModel maps subId to causeId`() {
        val out = ProtocolPumpResumeRspModel(timestamp = 1818L, command = 18, result = 1, mode = 7, subId = 43).transformToDomainModel()
        assertEquals(1818L, out.timestamp)
        assertEquals(18, out.command)
        assertEquals(1, out.result)
        assertEquals(7, out.mode)
        assertEquals(43, out.causeId)
    }

    @Test
    fun `ProtocolPatchInitRspModel maps mode`() {
        val out = ProtocolPatchInitRspModel(timestamp = 1919L, command = 19, mode = 8).transformToDomainModel()
        assertEquals(1919L, out.timestamp)
        assertEquals(19, out.command)
        assertEquals(8, out.mode)
    }

    @Test
    fun `ProtocolPatchDiscardRspModel maps to SetDiscardResponse`() {
        val out = ProtocolPatchDiscardRspModel(timestamp = 2020L, command = 20, result = 9).transformToDomainModel()
        assertEquals(2020L, out.timestamp)
        assertEquals(20, out.command)
        assertEquals(9, out.result)
    }

    @Test
    fun `ProtocolPatchBuzzInspectionRspModel maps to CheckBuzzResponse`() {
        val out = ProtocolPatchBuzzInspectionRspModel(timestamp = 2121L, command = 21, result = 10).transformToDomainModel()
        assertEquals(2121L, out.timestamp)
        assertEquals(21, out.command)
        assertEquals(10, out.result)
    }

    @Test
    fun `ProtocolPatchOperationDataRspModel maps useMin to useMinutes and rest`() {
        val out = ProtocolPatchOperationDataRspModel(
            timestamp = 2222L, command = 22, mode = 9, pulseCnt = 1000, totalNo = 5, count = 3, useMin = 480, remains = 88.5
        ).transformToDomainModel()
        assertEquals(2222L, out.timestamp)
        assertEquals(22, out.command)
        assertEquals(9, out.mode)
        assertEquals(1000, out.pulseCnt)
        assertEquals(5, out.totalNo)
        assertEquals(3, out.count)
        assertEquals(480, out.useMinutes)
        assertEquals(88.5, out.remains)
    }

    @Test
    fun `ProtocolPatchAddressRspModel maps macAddress to address and checkSum`() {
        val out = ProtocolPatchAddressRspModel(timestamp = 2323L, command = 23, macAddress = "AA:BB:CC:DD:EE:FF", checkSum = "1F").transformToDomainModel()
        assertEquals(2323L, out.timestamp)
        assertEquals(23, out.command)
        assertEquals("AA:BB:CC:DD:EE:FF", out.address)
        assertEquals("1F", out.checkSum)
    }

    @Test
    fun `ProtocolWarningMsgRptModel maps cause and value`() {
        val out = ProtocolWarningMsgRptModel(timestamp = 2424L, command = 24, cause = 11, value = 22).transformToDomainModel()
        assertEquals(2424L, out.timestamp)
        assertEquals(24, out.command)
        assertEquals(11, out.cause)
        assertEquals(22, out.value)
    }

    @Test
    fun `ProtocolAlertMsgRptModel maps cause and value`() {
        val out = ProtocolAlertMsgRptModel(timestamp = 2525L, command = 25, cause = 12, value = 23).transformToDomainModel()
        assertEquals(2525L, out.timestamp)
        assertEquals(25, out.command)
        assertEquals(12, out.cause)
        assertEquals(23, out.value)
    }

    @Test
    fun `ProtocolNoticeMsgRptModel maps cause and value`() {
        val out = ProtocolNoticeMsgRptModel(timestamp = 2626L, command = 26, cause = 13, value = 24).transformToDomainModel()
        assertEquals(2626L, out.timestamp)
        assertEquals(26, out.command)
        assertEquals(13, out.cause)
        assertEquals(24, out.value)
    }

    @Test
    fun `ProtocolMsgSolutionRspModel maps result subId cause`() {
        val out = ProtocolMsgSolutionRspModel(timestamp = 2727L, command = 27, result = 0, subId = 14, cause = 25).transformToDomainModel()
        assertEquals(2727L, out.timestamp)
        assertEquals(27, out.command)
        assertEquals(0, out.result)
        assertEquals(14, out.subId)
        assertEquals(25, out.cause)
    }

    @Test
    fun `ProtocolBasalProgramSetRspModel maps to SetBasalProgramResponse`() {
        val out = ProtocolBasalProgramSetRspModel(timestamp = 2828L, command = 28, result = 15).transformToDomainModel()
        assertEquals(2828L, out.timestamp)
        assertEquals(28, out.command)
        assertEquals(15, out.result)
    }

    @Test
    fun `ProtocolAdditionalBasalProgramSetRspModel maps to SetBasalProgramAdditionalResponse`() {
        val out = ProtocolAdditionalBasalProgramSetRspModel(timestamp = 2929L, command = 29, result = 16).transformToDomainModel()
        assertEquals(2929L, out.timestamp)
        assertEquals(29, out.command)
        assertEquals(16, out.result)
    }

    @Test
    fun `ProtocolBasalInfusionChangeRspModel maps to UpdateBasalProgramResponse`() {
        val out = ProtocolBasalInfusionChangeRspModel(timestamp = 3030L, command = 30, result = 17).transformToDomainModel()
        assertEquals(3030L, out.timestamp)
        assertEquals(30, out.command)
        assertEquals(17, out.result)
    }

    @Test
    fun `ProtocolAdditionalBasalInfusionChangeRspModel maps to UpdateBasalProgramAdditionalResponse`() {
        val out = ProtocolAdditionalBasalInfusionChangeRspModel(timestamp = 3131L, command = 31, result = 18).transformToDomainModel()
        assertEquals(3131L, out.timestamp)
        assertEquals(31, out.command)
        assertEquals(18, out.result)
    }

    @Test
    fun `ProtocolTempBasalInfusionRspModel maps to StartTempBasalProgramResponse`() {
        val out = ProtocolTempBasalInfusionRspModel(timestamp = 3232L, command = 32, result = 19).transformToDomainModel()
        assertEquals(3232L, out.timestamp)
        assertEquals(32, out.command)
        assertEquals(19, out.result)
    }

    @Test
    fun `ProtocolTempBasalInfusionCancelRspModel maps to CancelTempBasalProgramResponse`() {
        val out = ProtocolTempBasalInfusionCancelRspModel(timestamp = 3333L, command = 33, result = 20).transformToDomainModel()
        assertEquals(3333L, out.timestamp)
        assertEquals(33, out.command)
        assertEquals(20, out.result)
    }

    @Test
    fun `ProtocolBasalInfusionStartRspModel maps timestamp and command only`() {
        val out = ProtocolBasalInfusionStartRspModel(timestamp = 3434L, command = 34).transformToDomainModel()
        assertEquals(3434L, out.timestamp)
        assertEquals(34, out.command)
    }

    @Test
    fun `ProtocolBasalInfusionResumeRspModel maps segment speed period remains`() {
        val out = ProtocolBasalInfusionResumeRspModel(
            timestamp = 3535L, command = 35, segmentNo = 4, infusionSpeed = 1.75, infusionPeriod = 30, insulinRemains = 99.9
        ).transformToDomainModel()
        assertEquals(3535L, out.timestamp)
        assertEquals(35, out.command)
        assertEquals(4, out.segmentNo)
        assertEquals(1.75, out.infusionSpeed)
        assertEquals(30, out.infusionPeriod)
        assertEquals(99.9, out.insulinRemains)
    }

    @Test
    fun `ProtocolImmeBolusInfusionRspModel maps remains to remain and actionId expectedTime`() {
        val out = ProtocolImmeBolusInfusionRspModel(
            timestamp = 3636L, command = 36, actionId = 7, result = 0, expectedTime = 120, remains = 55.5
        ).transformToDomainModel()
        assertEquals(3636L, out.timestamp)
        assertEquals(36, out.command)
        assertEquals(0, out.result)
        assertEquals(7, out.actionId)
        assertEquals(120, out.expectedTime)
        assertEquals(55.5, out.remain)
    }

    @Test
    fun `ProtocolBolusInfusionCancelRspModel maps insulinRemains to remains and infusedAmount`() {
        val out = ProtocolBolusInfusionCancelRspModel(
            timestamp = 3737L, command = 37, result = 1, insulinRemains = 44.4, infusedAmount = 5.5
        ).transformToDomainModel()
        assertEquals(3737L, out.timestamp)
        assertEquals(37, out.command)
        assertEquals(1, out.result)
        assertEquals(44.4, out.remains)
        assertEquals(5.5, out.infusedAmount)
    }

    @Test
    fun `ProtocolExtendBolusInfusionRspModel maps result and expectedTime`() {
        val out = ProtocolExtendBolusInfusionRspModel(timestamp = 3838L, command = 38, result = 0, expectedTime = 240).transformToDomainModel()
        assertEquals(3838L, out.timestamp)
        assertEquals(38, out.command)
        assertEquals(0, out.result)
        assertEquals(240, out.expectedTime)
    }

    @Test
    fun `ProtocolExtendBolusInfusionCancelRspModel maps result and infusedAmount`() {
        val out = ProtocolExtendBolusInfusionCancelRspModel(timestamp = 3939L, command = 39, result = 2, infusedAmount = 6.25).transformToDomainModel()
        assertEquals(3939L, out.timestamp)
        assertEquals(39, out.command)
        assertEquals(2, out.result)
        assertEquals(6.25, out.infusedAmount)
    }

    @Test
    fun `ProtocolExtendBolusDelayRptModel maps delayedAmount and expectedTime`() {
        val out = ProtocolExtendBolusDelayRptModel(timestamp = 4040L, command = 40, delayedAmount = 7.5, expectedTime = 360).transformToDomainModel()
        assertEquals(4040L, out.timestamp)
        assertEquals(40, out.command)
        assertEquals(7.5, out.delayedAmount)
        assertEquals(360, out.expectedTime)
    }

    @Test
    fun `ProtocolPatchRecoveryRptModel maps timestamp and command only`() {
        val out = ProtocolPatchRecoveryRptModel(timestamp = 4141L, command = 41).transformToDomainModel()
        assertEquals(4141L, out.timestamp)
        assertEquals(41, out.command)
    }

    @Test
    fun `ProtocolAppAuthKeyAckRspModel maps value`() {
        val out = ProtocolAppAuthKeyAckRspModel(timestamp = 4242L, command = 42, value = 12345).transformToDomainModel()
        assertEquals(4242L, out.timestamp)
        assertEquals(42, out.command)
        assertEquals(12345, out.value)
    }

    @Test
    fun `ProtocolAppAuthAckRspModel maps result`() {
        val out = ProtocolAppAuthAckRspModel(timestamp = 4343L, command = 43, result = 21).transformToDomainModel()
        assertEquals(4343L, out.timestamp)
        assertEquals(43, out.command)
        assertEquals(21, out.result)
    }

    @Test
    fun `negative and zero edge values pass through unchanged`() {
        val out = ProtocolInfusionStatusInquiryRptModel(
            timestamp = 0L,
            command = 0,
            subId = 0,
            patchRunningTime = 0,
            insulinRemains = 0.0,
            infusedTotalBasalAmount = 0.0,
            infusedTotalBolusAmount = 0.0,
            pumpState = 0,
            mode = 0,
            infusedSetMin = 0,
            currentInfusedProgramVolume = 0.0,
            realInfusedTime = 0
        ).transformToDomainModel()
        assertEquals(0L, out.timestamp)
        assertEquals(0.0, out.remains)
        assertEquals(0, out.runningMinutes)
    }

    @Test
    fun `empty string fields pass through unchanged`() {
        val out = ProtocolPatchInformationInquiryDetailRptModel(
            timestamp = 1L, command = 1, result = 0, firmVersion = "", bootDateTime = "", modelName = ""
        ).transformToDomainModel()
        assertEquals("", out.firmVersion)
        assertEquals("", out.bootDateTime)
        assertEquals("", out.modelName)
    }
}
