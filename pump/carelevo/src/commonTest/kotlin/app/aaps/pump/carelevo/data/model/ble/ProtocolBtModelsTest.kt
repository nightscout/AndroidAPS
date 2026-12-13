package app.aaps.pump.carelevo.data.model.ble

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

/**
 * Pure-logic tests for the Carelevo BLE protocol model/response value classes.
 *
 * These are all data classes / a sealed class with no parse or derive logic, so coverage
 * is driven by construction, property access, the [ProtocolRspModel] interface contract,
 * and the compiler-generated equals/hashCode/copy/toString/componentN members.
 */
internal class ProtocolBtModelsTest {

    // ---------------------------------------------------------------------------------------------
    // ProtocolSegmentModel (request model)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `ProtocolSegmentModel exposes its fields`() {
        val model = ProtocolSegmentModel(injectHour = 3, injectMin = 45, injectSpeed = 1.25)
        assertEquals(3, model.injectHour)
        assertEquals(45, model.injectMin)
        assertEquals(1.25, model.injectSpeed)
    }

    @Test
    fun `ProtocolSegmentModel is a ProtocolRequestModel`() {
        val model: ProtocolRequestModel = ProtocolSegmentModel(0, 0, 0.0)
        assertIs<ProtocolSegmentModel>(model)
    }

    @Test
    fun `ProtocolSegmentModel equals hashCode copy componentN`() {
        val a = ProtocolSegmentModel(1, 2, 3.0)
        val b = ProtocolSegmentModel(1, 2, 3.0)
        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
        assertEquals(ProtocolSegmentModel(1, 9, 3.0), a.copy(injectMin = 9))
        assertNotEquals(ProtocolSegmentModel(9, 2, 3.0), a)
        assertEquals(1, a.component1())
        assertEquals(2, a.component2())
        assertEquals(3.0, a.component3())
        assertContains(a.toString(), "injectSpeed=3.0")
    }

    // ---------------------------------------------------------------------------------------------
    // ProtocolRspModel interface contract — every response carries timestamp + command
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `all rsp models expose timestamp and command via interface`() {
        val ts = 1_700_000_000_000L
        val cmd = 0x42
        val models: List<ProtocolRspModel> = listOf(
            ProtocolSetTimeRspModel(ts, cmd, result = 0),
            ProtocolAppAuthKeyAckRspModel(ts, cmd, value = 1),
            ProtocolAppAuthAckRspModel(ts, cmd, result = 0),
            ProtocolSafetyCheckRspModel(ts, cmd, result = 0, insulinVolume = 200, durationSeconds = 30),
            ProtocolInfusionThresholdRspModel(ts, cmd, type = 1, result = 0),
            ProtocolBuzzUsageChangeRspModel(ts, cmd, result = 0),
            ProtocolCannulaInsertionStatusRspModel(ts, cmd, result = 0),
            ProtocolCannulaInsertionAckRspModel(ts, cmd, result = 0),
            ProtocolPatchThresholdSetRspModel(ts, cmd, result = 0),
            ProtocolPatchAlertAlarmSetRspModel(ts, cmd, result = 0),
            ProtocolNoticeThresholdRspModel(ts, cmd, result = 0, type = 2),
            ProtocolPatchExpiryExtendRspModel(ts, cmd, result = 0),
            ProtocolPumpStopRspModel(ts, cmd, result = 0),
            ProtocolPumpResumeRspModel(ts, cmd, result = 0, mode = 1, subId = 2),
            ProtocolPumpStopRptModel(ts, cmd, result = 0, cause = 1, mode = 2, subId = 3, completedBolusInfusionVolume = 1.5, unInfusedExtendBolusVolume = 0.5, temperature = 25),
            ProtocolInfusionStatusInquiryRptModel(ts, cmd, subId = 1, patchRunningTime = 100, insulinRemains = 150.0, infusedTotalBasalAmount = 10.0, infusedTotalBolusAmount = 5.0, pumpState = 1, mode = 2, infusedSetMin = 60, currentInfusedProgramVolume = 2.0, realInfusedTime = 55),
            ProtocolPatchInformationInquiryRptModel(ts, cmd, result = 0, serialNum = "SN123"),
            ProtocolPatchInformationInquiryDetailRptModel(ts, cmd, result = 0, firmVersion = "1.0.0", bootDateTime = "2026-07-16", modelName = "CL-1"),
            ProtocolThresholdRetrieveRspModel(ts, cmd, result = 0, insulinDeficiencyAlarmThreshold = 20, expiryAlarmThreshold = 72),
            ProtocolPatchDiscardRspModel(ts, cmd, result = 0),
            ProtocolPatchBuzzInspectionRspModel(ts, cmd, result = 0),
            ProtocolPatchOperationDataRspModel(ts, cmd, mode = 1, pulseCnt = 10, totalNo = 5, count = 2, useMin = 30, remains = 99.5),
            ProtocolAppStatusRspModel(ts, cmd, status = 1),
            ProtocolGlucoseMeasurementAlarmTimerRspModel(ts, cmd, timerId = 3, minutes = 15),
            ProtocolGlucoseTimerForCGMRspModel(ts, cmd, result = 0, triggerType = 1),
            ProtocolGlucoseTimerRptModel(ts, cmd),
            ProtocolPatchAddressRspModel(ts, cmd, macAddress = "AA:BB:CC:DD:EE:FF", checkSum = "1F"),
            ProtocolWarningMsgRptModel(ts, cmd, cause = 1, value = 10),
            ProtocolAlertMsgRptModel(ts, cmd, cause = 2, value = 20),
            ProtocolNoticeMsgRptModel(ts, cmd, cause = 3, value = 30),
            ProtocolMsgSolutionRspModel(ts, cmd, result = 0, subId = 1, cause = 2),
            ProtocolPatchInitRspModel(ts, cmd, mode = 1),
            ProtocolPatchRecoveryRptModel(ts, cmd),
            ProtocolAdditionalPrimingRspModel(ts, cmd, result = 0),
            ProtocolBasalProgramSetRspModel(ts, cmd, result = 0),
            ProtocolAdditionalBasalProgramSetRspModel(ts, cmd, result = 0),
            ProtocolBasalInfusionChangeRspModel(ts, cmd, result = 0),
            ProtocolAdditionalBasalInfusionChangeRspModel(ts, cmd, result = 0),
            ProtocolBasalInfusionResumeRspModel(ts, cmd, segmentNo = 1, infusionSpeed = 1.0, infusionPeriod = 30, insulinRemains = 100.0),
            ProtocolTempBasalInfusionRspModel(ts, cmd, result = 0),
            ProtocolBasalInfusionStartRspModel(ts, cmd),
            ProtocolTempBasalInfusionCancelRspModel(ts, cmd, result = 0),
            ProtocolImmeBolusInfusionRspModel(ts, cmd, actionId = 7, result = 0, expectedTime = 120, remains = 99.0),
            ProtocolExtendBolusInfusionRspModel(ts, cmd, result = 0, expectedTime = 300),
            ProtocolExtendBolusInfusionCancelRspModel(ts, cmd, result = 0, infusedAmount = 1.5),
            ProtocolBolusInfusionCancelRspModel(ts, cmd, result = 0, insulinRemains = 98.0, infusedAmount = 2.0),
            ProtocolExtendBolusDelayRptModel(ts, cmd, delayedAmount = 0.5, expectedTime = 60)
        )
        assertEquals(47, models.size)
        models.forEach {
            assertEquals(ts, it.timestamp)
            assertEquals(cmd, it.command)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Field-level assertions for models carrying extra payload
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `ProtocolSetTimeRspModel fields`() {
        val m = ProtocolSetTimeRspModel(1L, 2, result = 3)
        assertEquals(3, m.result)
        assertEquals(9, m.copy(result = 9).result)
        assertEquals(ProtocolSetTimeRspModel(1L, 2, 3), m)
    }

    @Test
    fun `ProtocolAppAuthKeyAckRspModel fields`() {
        val m = ProtocolAppAuthKeyAckRspModel(1L, 2, value = 5)
        assertEquals(5, m.value)
        assertNotEquals(ProtocolAppAuthKeyAckRspModel(1L, 2, value = 6), m)
    }

    @Test
    fun `ProtocolAppAuthAckRspModel fields`() {
        assertEquals(7, ProtocolAppAuthAckRspModel(1L, 2, result = 7).result)
    }

    @Test
    fun `ProtocolSafetyCheckRspModel fields`() {
        val m = ProtocolSafetyCheckRspModel(1L, 2, result = 0, insulinVolume = 200, durationSeconds = 45)
        assertEquals(0, m.result)
        assertEquals(200, m.insulinVolume)
        assertEquals(45, m.durationSeconds)
    }

    @Test
    fun `ProtocolInfusionThresholdRspModel fields`() {
        val m = ProtocolInfusionThresholdRspModel(1L, 2, type = 4, result = 0)
        assertEquals(4, m.type)
        assertEquals(0, m.result)
    }

    @Test
    fun `ProtocolNoticeThresholdRspModel fields`() {
        val m = ProtocolNoticeThresholdRspModel(1L, 2, result = 1, type = 8)
        assertEquals(1, m.result)
        assertEquals(8, m.type)
    }

    @Test
    fun `ProtocolPumpResumeRspModel fields`() {
        val m = ProtocolPumpResumeRspModel(1L, 2, result = 0, mode = 3, subId = 4)
        assertEquals(3, m.mode)
        assertEquals(4, m.subId)
    }

    @Test
    fun `ProtocolPumpStopRptModel fields`() {
        val m = ProtocolPumpStopRptModel(
            timestamp = 1L, command = 2, result = 0, cause = 5, mode = 1, subId = 2,
            completedBolusInfusionVolume = 3.5, unInfusedExtendBolusVolume = 1.25, temperature = 30
        )
        assertEquals(5, m.cause)
        assertEquals(1, m.mode)
        assertEquals(2, m.subId)
        assertEquals(3.5, m.completedBolusInfusionVolume)
        assertEquals(1.25, m.unInfusedExtendBolusVolume)
        assertEquals(30, m.temperature)
    }

    @Test
    fun `ProtocolInfusionStatusInquiryRptModel fields`() {
        val m = ProtocolInfusionStatusInquiryRptModel(
            timestamp = 1L, command = 2, subId = 3, patchRunningTime = 200, insulinRemains = 150.5,
            infusedTotalBasalAmount = 10.5, infusedTotalBolusAmount = 5.25, pumpState = 2, mode = 1,
            infusedSetMin = 120, currentInfusedProgramVolume = 2.75, realInfusedTime = 118
        )
        assertEquals(3, m.subId)
        assertEquals(200, m.patchRunningTime)
        assertEquals(150.5, m.insulinRemains)
        assertEquals(10.5, m.infusedTotalBasalAmount)
        assertEquals(5.25, m.infusedTotalBolusAmount)
        assertEquals(2, m.pumpState)
        assertEquals(1, m.mode)
        assertEquals(120, m.infusedSetMin)
        assertEquals(2.75, m.currentInfusedProgramVolume)
        assertEquals(118, m.realInfusedTime)
    }

    @Test
    fun `ProtocolPatchInformationInquiryRptModel fields`() {
        val m = ProtocolPatchInformationInquiryRptModel(1L, 2, result = 0, serialNum = "SN-9")
        assertEquals("SN-9", m.serialNum)
        assertEquals(0, m.result)
    }

    @Test
    fun `ProtocolPatchInformationInquiryDetailRptModel fields`() {
        val m = ProtocolPatchInformationInquiryDetailRptModel(
            1L, 2, result = 0, firmVersion = "2.1.0", bootDateTime = "2026-07-16 10:00", modelName = "CL-Pro"
        )
        assertEquals("2.1.0", m.firmVersion)
        assertEquals("2026-07-16 10:00", m.bootDateTime)
        assertEquals("CL-Pro", m.modelName)
    }

    @Test
    fun `ProtocolThresholdRetrieveRspModel fields`() {
        val m = ProtocolThresholdRetrieveRspModel(1L, 2, result = 0, insulinDeficiencyAlarmThreshold = 25, expiryAlarmThreshold = 72)
        assertEquals(25, m.insulinDeficiencyAlarmThreshold)
        assertEquals(72, m.expiryAlarmThreshold)
    }

    @Test
    fun `ProtocolPatchOperationDataRspModel fields`() {
        val m = ProtocolPatchOperationDataRspModel(1L, 2, mode = 1, pulseCnt = 12, totalNo = 5, count = 2, useMin = 30, remains = 88.5)
        assertEquals(1, m.mode)
        assertEquals(12, m.pulseCnt)
        assertEquals(5, m.totalNo)
        assertEquals(2, m.count)
        assertEquals(30, m.useMin)
        assertEquals(88.5, m.remains)
    }

    @Test
    fun `ProtocolAppStatusRspModel fields`() {
        assertEquals(9, ProtocolAppStatusRspModel(1L, 2, status = 9).status)
    }

    @Test
    fun `ProtocolGlucoseMeasurementAlarmTimerRspModel fields`() {
        val m = ProtocolGlucoseMeasurementAlarmTimerRspModel(1L, 2, timerId = 4, minutes = 15)
        assertEquals(4, m.timerId)
        assertEquals(15, m.minutes)
    }

    @Test
    fun `ProtocolGlucoseTimerForCGMRspModel fields`() {
        val m = ProtocolGlucoseTimerForCGMRspModel(1L, 2, result = 0, triggerType = 3)
        assertEquals(0, m.result)
        assertEquals(3, m.triggerType)
    }

    @Test
    fun `ProtocolPatchAddressRspModel fields`() {
        val m = ProtocolPatchAddressRspModel(1L, 2, macAddress = "AA:BB:CC:DD:EE:FF", checkSum = "3C")
        assertEquals("AA:BB:CC:DD:EE:FF", m.macAddress)
        assertEquals("3C", m.checkSum)
    }

    @Test
    fun `ProtocolWarningMsgRptModel fields`() {
        val m = ProtocolWarningMsgRptModel(1L, 2, cause = 11, value = 22)
        assertEquals(11, m.cause)
        assertEquals(22, m.value)
    }

    @Test
    fun `ProtocolAlertMsgRptModel fields`() {
        val m = ProtocolAlertMsgRptModel(1L, 2, cause = 33, value = 44)
        assertEquals(33, m.cause)
        assertEquals(44, m.value)
    }

    @Test
    fun `ProtocolNoticeMsgRptModel fields`() {
        val m = ProtocolNoticeMsgRptModel(1L, 2, cause = 55, value = 66)
        assertEquals(55, m.cause)
        assertEquals(66, m.value)
    }

    @Test
    fun `three message rpt models with equal payload are still distinct types`() {
        val warning = ProtocolWarningMsgRptModel(1L, 2, cause = 1, value = 1)
        val alert = ProtocolAlertMsgRptModel(1L, 2, cause = 1, value = 1)
        val notice = ProtocolNoticeMsgRptModel(1L, 2, cause = 1, value = 1)
        assertNotEquals<Any?>(alert, warning)
        assertNotEquals<Any?>(notice, alert)
        assertNotEquals<Any?>(notice, warning)
    }

    @Test
    fun `ProtocolMsgSolutionRspModel fields`() {
        val m = ProtocolMsgSolutionRspModel(1L, 2, result = 0, subId = 3, cause = 7)
        assertEquals(0, m.result)
        assertEquals(3, m.subId)
        assertEquals(7, m.cause)
    }

    @Test
    fun `ProtocolPatchInitRspModel fields`() {
        assertEquals(4, ProtocolPatchInitRspModel(1L, 2, mode = 4).mode)
    }

    @Test
    fun `ProtocolBasalInfusionResumeRspModel fields`() {
        val m = ProtocolBasalInfusionResumeRspModel(1L, 2, segmentNo = 3, infusionSpeed = 1.5, infusionPeriod = 60, insulinRemains = 120.0)
        assertEquals(3, m.segmentNo)
        assertEquals(1.5, m.infusionSpeed)
        assertEquals(60, m.infusionPeriod)
        assertEquals(120.0, m.insulinRemains)
    }

    @Test
    fun `ProtocolImmeBolusInfusionRspModel fields`() {
        val m = ProtocolImmeBolusInfusionRspModel(1L, 2, actionId = 8, result = 0, expectedTime = 150, remains = 95.5)
        assertEquals(8, m.actionId)
        assertEquals(0, m.result)
        assertEquals(150, m.expectedTime)
        assertEquals(95.5, m.remains)
    }

    @Test
    fun `ProtocolExtendBolusInfusionRspModel fields`() {
        val m = ProtocolExtendBolusInfusionRspModel(1L, 2, result = 0, expectedTime = 900)
        assertEquals(0, m.result)
        assertEquals(900, m.expectedTime)
    }

    @Test
    fun `ProtocolExtendBolusInfusionCancelRspModel fields`() {
        val m = ProtocolExtendBolusInfusionCancelRspModel(1L, 2, result = 0, infusedAmount = 1.75)
        assertEquals(0, m.result)
        assertEquals(1.75, m.infusedAmount)
    }

    @Test
    fun `ProtocolBolusInfusionCancelRspModel fields`() {
        val m = ProtocolBolusInfusionCancelRspModel(1L, 2, result = 0, insulinRemains = 97.5, infusedAmount = 2.5)
        assertEquals(0, m.result)
        assertEquals(97.5, m.insulinRemains)
        assertEquals(2.5, m.infusedAmount)
    }

    @Test
    fun `ProtocolExtendBolusDelayRptModel fields`() {
        val m = ProtocolExtendBolusDelayRptModel(1L, 2, delayedAmount = 0.75, expectedTime = 120)
        assertEquals(0.75, m.delayedAmount)
        assertEquals(120, m.expectedTime)
    }

    @Test
    fun `result-only rsp models carry their single payload`() {
        assertEquals(1, ProtocolBuzzUsageChangeRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolCannulaInsertionStatusRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolCannulaInsertionAckRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPatchThresholdSetRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPatchAlertAlarmSetRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPatchExpiryExtendRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPumpStopRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPatchDiscardRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolPatchBuzzInspectionRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolAdditionalPrimingRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolBasalProgramSetRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolAdditionalBasalProgramSetRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolBasalInfusionChangeRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolAdditionalBasalInfusionChangeRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolTempBasalInfusionRspModel(1L, 2, result = 1).result)
        assertEquals(1, ProtocolTempBasalInfusionCancelRspModel(1L, 2, result = 1).result)
    }

    @Test
    fun `parameterless-payload rpt models only carry timestamp and command`() {
        val glucose = ProtocolGlucoseTimerRptModel(1L, 2)
        val start = ProtocolBasalInfusionStartRspModel(3L, 4)
        val recovery = ProtocolPatchRecoveryRptModel(5L, 6)
        assertEquals(1L, glucose.timestamp)
        assertEquals(2, glucose.command)
        assertEquals(3L, start.timestamp)
        assertEquals(4, start.command)
        assertEquals(5L, recovery.timestamp)
        assertEquals(6, recovery.command)
        assertEquals(ProtocolGlucoseTimerRptModel(1L, 2), glucose)
        assertNotEquals(ProtocolGlucoseTimerRptModel(1L, 3), glucose)
    }

    // ---------------------------------------------------------------------------------------------
    // BleResponse sealed hierarchy
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `BleResponse RspResponse wraps typed data`() {
        val payload = ProtocolAppStatusRspModel(1L, 2, status = 1)
        val response: BleResponse<ProtocolAppStatusRspModel> = BleResponse.RspResponse(payload)
        assertIs<BleResponse.RspResponse<*>>(response)
        assertSame(payload, (response as BleResponse.RspResponse).data)
    }

    @Test
    fun `BleResponse RspResponse equals hashCode copy`() {
        val a = BleResponse.RspResponse("payload")
        val b = BleResponse.RspResponse("payload")
        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
        assertEquals(BleResponse.RspResponse("other"), a.copy(data = "other"))
        assertEquals("payload", a.component1())
    }

    @Test
    fun `BleResponse Failure carries a message`() {
        val failure: BleResponse<Nothing> = BleResponse.Failure("timeout")
        assertIs<BleResponse.Failure>(failure)
        assertEquals("timeout", failure.message)
        assertEquals(BleResponse.Failure("timeout"), failure)
        assertNotEquals(BleResponse.Failure("other"), failure)
        assertEquals("x", failure.copy(message = "x").message)
    }

    @Test
    fun `BleResponse Error carries a throwable`() {
        val cause = IllegalStateException("boom")
        val error: BleResponse<Nothing> = BleResponse.Error(cause)
        assertIs<BleResponse.Error>(error)
        assertSame(cause, error.e)
        assertEquals(BleResponse.Error(cause), error)
        assertSame(cause, error.copy(e = cause).e)
    }

    @Test
    fun `BleResponse subtypes are distinguishable in a when`() {
        fun describe(r: BleResponse<Int>): String = when (r) {
            is BleResponse.RspResponse -> "rsp:${r.data}"
            is BleResponse.Failure     -> "fail:${r.message}"
            is BleResponse.Error       -> "err:${r.e.message}"
        }
        assertEquals("rsp:7", describe(BleResponse.RspResponse(7)))
        assertEquals("fail:nope", describe(BleResponse.Failure("nope")))
        assertEquals("err:bad", describe(BleResponse.Error(RuntimeException("bad"))))
    }

    @Test
    fun `BleResponse RspResponse and Failure are not equal`() {
        val rsp: BleResponse<String> = BleResponse.RspResponse("x")
        val fail: BleResponse<String> = BleResponse.Failure("x")
        assertNotEquals(fail, rsp)
    }
}
