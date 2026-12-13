package app.aaps.pump.carelevo.domain.model.bt

import app.aaps.pump.carelevo.domain.model.basal.CarelevoBasalSegment
import app.aaps.pump.carelevo.domain.model.bt.AlertMessageResult.Companion.codeToAlertMessageCommand
import app.aaps.pump.carelevo.domain.model.bt.AlertMessageResult.Companion.commandToCode as alertToCode
import app.aaps.pump.carelevo.domain.model.bt.InfusionInfoResult.Companion.codeToInfusionInfoCommand
import app.aaps.pump.carelevo.domain.model.bt.InfusionInfoResult.Companion.commandToCode as infusionInfoToCode
import app.aaps.pump.carelevo.domain.model.bt.InfusionModeResult.Companion.codeToInfusionModeCommand
import app.aaps.pump.carelevo.domain.model.bt.InfusionModeResult.Companion.commandToCode as infusionModeToCode
import app.aaps.pump.carelevo.domain.model.bt.NoticeMessageResult.Companion.codeToNoticeMessageCommand
import app.aaps.pump.carelevo.domain.model.bt.NoticeMessageResult.Companion.commandToCode as noticeToCode
import app.aaps.pump.carelevo.domain.model.bt.PumpStateResult.Companion.codeToPumpStateCommand
import app.aaps.pump.carelevo.domain.model.bt.PumpStateResult.Companion.commandToCode as pumpStateToCode
import app.aaps.pump.carelevo.domain.model.bt.Result.Companion.codeToResultCommand
import app.aaps.pump.carelevo.domain.model.bt.Result.Companion.commandToCode as resultToCode
import app.aaps.pump.carelevo.domain.model.bt.SafetyCheckResult.Companion.codeToSafetyCheckCommand
import app.aaps.pump.carelevo.domain.model.bt.SafetyCheckResult.Companion.commandToCode as safetyToCode
import app.aaps.pump.carelevo.domain.model.bt.SetBasalProgramResult.Companion.codeToSetBasalProgramCommand
import app.aaps.pump.carelevo.domain.model.bt.SetBasalProgramResult.Companion.commandToCode as setBasalToCode
import app.aaps.pump.carelevo.domain.model.bt.SetBolusProgramResult.Companion.codeToSetBolusProgramCommand
import app.aaps.pump.carelevo.domain.model.bt.SetBolusProgramResult.Companion.commandToCode as setBolusToCode
import app.aaps.pump.carelevo.domain.model.bt.StopPumpResult.Companion.codeToStopPumpCommand
import app.aaps.pump.carelevo.domain.model.bt.StopPumpResult.Companion.commandToCode as stopPumpToCode
import app.aaps.pump.carelevo.domain.model.bt.WarningMessageResult.Companion.codeToWarningMessageCommand
import app.aaps.pump.carelevo.domain.model.bt.WarningMessageResult.Companion.commandToCode as warningToCode
import app.aaps.pump.carelevo.domain.type.AlarmCause
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure-logic unit tests for the Carelevo BT domain layer:
 *  - every enum <-> wire-code mapping in [CarelevoBtEnums] (both directions incl. the `else` default),
 *  - protocol classification in [isPatchProtocol] / [isBasalProtocol] / [isBolusProtocol],
 *  - the response -> result-model dispatch in [createPatchResultModel] / [createBasalResultModel] /
 *    [createBolusResultModel] (every branch + the null fall-through),
 *  - data-class construction for the request DTOs.
 */
internal class CarelevoBtModelTest {

    private val ts = 1_000L
    private val patchCmd = 0x11   // isPatchProtocol == true
    private val basalCmd = 0x13   // isBasalProtocol == true
    private val bolusCmd = 0x24   // isBolusProtocol == true

    // ---------------------------------------------------------------------------------------------
    // Result
    // ---------------------------------------------------------------------------------------------

    @Test fun `Result commandToCode maps every value`() {
        assertEquals(0, Result.SUCCESS.resultToCode())
        assertEquals(1, Result.FAILED.resultToCode())
    }

    @Test fun `Result codeToResultCommand maps codes and default`() {
        assertEquals(Result.SUCCESS, 0.codeToResultCommand())
        assertEquals(Result.FAILED, 1.codeToResultCommand())
        assertEquals(Result.FAILED, 99.codeToResultCommand())
        assertEquals(Result.FAILED, (-5).codeToResultCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // SafetyCheckResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `SafetyCheckResult commandToCode maps every value`() {
        assertEquals(0, SafetyCheckResult.SUCCESS.safetyToCode())
        assertEquals(1, SafetyCheckResult.INSULIN_DEFICIENCY.safetyToCode())
        assertEquals(2, SafetyCheckResult.EXPIRED.safetyToCode())
        assertEquals(3, SafetyCheckResult.LOW_VOLTAGE.safetyToCode())
        assertEquals(11, SafetyCheckResult.PATCH_ERROR.safetyToCode())
        assertEquals(12, SafetyCheckResult.PUMP_ERROR.safetyToCode())
        assertEquals(4, SafetyCheckResult.REP_REQUEST.safetyToCode())
        assertEquals(18, SafetyCheckResult.REP_REQUEST1.safetyToCode())
        assertEquals(-1, SafetyCheckResult.FAILED.safetyToCode())
    }

    @Test fun `SafetyCheckResult codeToSafetyCheckCommand maps codes and default`() {
        assertEquals(SafetyCheckResult.SUCCESS, 0.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.INSULIN_DEFICIENCY, 1.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.EXPIRED, 2.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.LOW_VOLTAGE, 3.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.PATCH_ERROR, 11.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.PUMP_ERROR, 12.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.REP_REQUEST, 4.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.REP_REQUEST1, 18.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.FAILED, 99.codeToSafetyCheckCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // SetBasalProgramResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `SetBasalProgramResult commandToCode maps every value`() {
        assertEquals(0, SetBasalProgramResult.SUCCESS.setBasalToCode())
        assertEquals(1, SetBasalProgramResult.INSULIN_DEFICIENCY.setBasalToCode())
        assertEquals(2, SetBasalProgramResult.EXPIRED.setBasalToCode())
        assertEquals(3, SetBasalProgramResult.LOW_VOLTAGE.setBasalToCode())
        assertEquals(4, SetBasalProgramResult.ABNORMAL_TEMP.setBasalToCode())
        assertEquals(12, SetBasalProgramResult.PUMP_ERROR.setBasalToCode())
        assertEquals(19, SetBasalProgramResult.ABNORMAL_PROGRAM.setBasalToCode())
        assertEquals(20, SetBasalProgramResult.EXCEED_LIMIT.setBasalToCode())
        assertEquals(-1, SetBasalProgramResult.FAILED.setBasalToCode())
    }

    @Test fun `SetBasalProgramResult codeToSetBasalProgramCommand maps codes and default`() {
        assertEquals(SetBasalProgramResult.SUCCESS, 0.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.INSULIN_DEFICIENCY, 1.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.EXPIRED, 2.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.LOW_VOLTAGE, 3.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.ABNORMAL_TEMP, 4.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.PUMP_ERROR, 12.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.ABNORMAL_PROGRAM, 19.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.EXCEED_LIMIT, 20.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.FAILED, 77.codeToSetBasalProgramCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // SetBolusProgramResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `SetBolusProgramResult commandToCode maps every value`() {
        assertEquals(0, SetBolusProgramResult.SUCCESS.setBolusToCode())
        assertEquals(1, SetBolusProgramResult.INSULIN_DEFICIENCY.setBolusToCode())
        assertEquals(2, SetBolusProgramResult.EXPIRED.setBolusToCode())
        assertEquals(3, SetBolusProgramResult.LOW_VOLTAGE.setBolusToCode())
        assertEquals(4, SetBolusProgramResult.ABNORMAL_TEMP.setBolusToCode())
        assertEquals(12, SetBolusProgramResult.PUMP_ERROR.setBolusToCode())
        assertEquals(20, SetBolusProgramResult.EXCEED_LIMIT.setBolusToCode())
        assertEquals(-1, SetBolusProgramResult.FAILED.setBolusToCode())
    }

    @Test fun `SetBolusProgramResult codeToSetBolusProgramCommand maps codes and default`() {
        assertEquals(SetBolusProgramResult.SUCCESS, 0.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.INSULIN_DEFICIENCY, 1.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.EXPIRED, 2.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.LOW_VOLTAGE, 3.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.ABNORMAL_TEMP, 4.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.PUMP_ERROR, 12.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.EXCEED_LIMIT, 20.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.FAILED, 50.codeToSetBolusProgramCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // StopPumpResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `StopPumpResult commandToCode maps every value`() {
        assertEquals(0, StopPumpResult.BY_REQ.stopPumpToCode())
        assertEquals(1, StopPumpResult.INSULIN_DEFICIENCY.stopPumpToCode())
        assertEquals(2, StopPumpResult.ABNORMAL_PUMP.stopPumpToCode())
        assertEquals(3, StopPumpResult.LOW_VOLTAGE.stopPumpToCode())
        assertEquals(4, StopPumpResult.ABNORMAL_TEMP.stopPumpToCode())
        assertEquals(5, StopPumpResult.NOT_USED.stopPumpToCode())
        assertEquals(12, StopPumpResult.PUMP_ERROR.stopPumpToCode())
        assertEquals(29, StopPumpResult.BY_LGS.stopPumpToCode())
        assertEquals(-1, StopPumpResult.ERROR.stopPumpToCode())
    }

    @Test fun `StopPumpResult codeToStopPumpCommand maps codes and default`() {
        assertEquals(StopPumpResult.BY_REQ, 0.codeToStopPumpCommand())
        assertEquals(StopPumpResult.INSULIN_DEFICIENCY, 1.codeToStopPumpCommand())
        assertEquals(StopPumpResult.ABNORMAL_PUMP, 2.codeToStopPumpCommand())
        assertEquals(StopPumpResult.LOW_VOLTAGE, 3.codeToStopPumpCommand())
        assertEquals(StopPumpResult.ABNORMAL_TEMP, 4.codeToStopPumpCommand())
        assertEquals(StopPumpResult.NOT_USED, 5.codeToStopPumpCommand())
        assertEquals(StopPumpResult.PUMP_ERROR, 12.codeToStopPumpCommand())
        assertEquals(StopPumpResult.BY_LGS, 29.codeToStopPumpCommand())
        assertEquals(StopPumpResult.ERROR, 99.codeToStopPumpCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // InfusionModeResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `InfusionModeResult commandToCode maps every value`() {
        assertEquals(1, InfusionModeResult.BASAL.infusionModeToCode())
        assertEquals(2, InfusionModeResult.TEMP_BASAL.infusionModeToCode())
        assertEquals(3, InfusionModeResult.IMME_BOLUS.infusionModeToCode())
        assertEquals(4, InfusionModeResult.EXTEND_IMME_BOLUS.infusionModeToCode())
        assertEquals(5, InfusionModeResult.EXTEND_BOLUS.infusionModeToCode())
        assertEquals(-1, InfusionModeResult.ERROR.infusionModeToCode())
    }

    @Test fun `InfusionModeResult codeToInfusionModeCommand maps codes and default`() {
        assertEquals(InfusionModeResult.BASAL, 1.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.TEMP_BASAL, 2.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.IMME_BOLUS, 3.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.EXTEND_IMME_BOLUS, 4.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.EXTEND_BOLUS, 5.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.ERROR, 0.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.ERROR, 99.codeToInfusionModeCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // InfusionInfoResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `InfusionInfoResult commandToCode maps every value`() {
        assertEquals(0, InfusionInfoResult.BY_REQ.infusionInfoToCode())
        assertEquals(1, InfusionInfoResult.BY_REMAIN_REQ.infusionInfoToCode())
        assertEquals(2, InfusionInfoResult.BY_30MIN_RPT.infusionInfoToCode())
        assertEquals(3, InfusionInfoResult.BY_RECONNECT.infusionInfoToCode())
        assertEquals(-1, InfusionInfoResult.ERROR.infusionInfoToCode())
    }

    @Test fun `InfusionInfoResult codeToInfusionInfoCommand maps codes and default`() {
        assertEquals(InfusionInfoResult.BY_REQ, 0.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_REMAIN_REQ, 1.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_30MIN_RPT, 2.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_RECONNECT, 3.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.ERROR, 42.codeToInfusionInfoCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // PumpStateResult (decode receiver is nullable Int?)
    // ---------------------------------------------------------------------------------------------

    @Test fun `PumpStateResult commandToCode maps every value`() {
        assertEquals(0, PumpStateResult.READY.pumpStateToCode())
        assertEquals(1, PumpStateResult.PRIMING.pumpStateToCode())
        assertEquals(2, PumpStateResult.RUNNING.pumpStateToCode())
        assertEquals(3, PumpStateResult.ERROR.pumpStateToCode())
    }

    @Test fun `PumpStateResult codeToPumpStateCommand maps codes default and null`() {
        assertEquals(PumpStateResult.READY, 0.codeToPumpStateCommand())
        assertEquals(PumpStateResult.PRIMING, 1.codeToPumpStateCommand())
        assertEquals(PumpStateResult.RUNNING, 2.codeToPumpStateCommand())
        assertEquals(PumpStateResult.ERROR, 3.codeToPumpStateCommand())
        assertEquals(PumpStateResult.ERROR, 99.codeToPumpStateCommand())
        val nullCode: Int? = null
        assertEquals(PumpStateResult.ERROR, nullCode.codeToPumpStateCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // WarningMessageResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `WarningMessageResult commandToCode maps every value`() {
        assertEquals(1, WarningMessageResult.INSULIN_DEFICIENCY.warningToCode())
        assertEquals(2, WarningMessageResult.EXPIRED.warningToCode())
        assertEquals(3, WarningMessageResult.LOW_VOLTAGE.warningToCode())
        assertEquals(4, WarningMessageResult.ABNORMAL_TEMP.warningToCode())
        assertEquals(5, WarningMessageResult.NOT_USED.warningToCode())
        assertEquals(6, WarningMessageResult.BLE_CONNECT.warningToCode())
        assertEquals(7, WarningMessageResult.NOT_STARTED_BASAL.warningToCode())
        assertEquals(10, WarningMessageResult.EXTENDED_EXPIRED.warningToCode())
        assertEquals(12, WarningMessageResult.PUMP_ERROR.warningToCode())
        assertEquals(99, WarningMessageResult.CANNULA_ERROR.warningToCode())
        assertEquals(-1, WarningMessageResult.ERROR.warningToCode())
    }

    @Test fun `WarningMessageResult codeToWarningMessageCommand maps codes and default`() {
        assertEquals(WarningMessageResult.INSULIN_DEFICIENCY, 1.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.EXPIRED, 2.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.LOW_VOLTAGE, 3.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.ABNORMAL_TEMP, 4.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.NOT_USED, 5.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.BLE_CONNECT, 6.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.NOT_STARTED_BASAL, 7.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.EXTENDED_EXPIRED, 10.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.PUMP_ERROR, 12.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.CANNULA_ERROR, 99.codeToWarningMessageCommand())
        assertEquals(WarningMessageResult.ERROR, 0.codeToWarningMessageCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // AlertMessageResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `AlertMessageResult commandToCode maps every value`() {
        assertEquals(1, AlertMessageResult.INSULIN_LOW.alertToCode())
        assertEquals(2, AlertMessageResult.EXPIRED_ALERT.alertToCode())
        assertEquals(3, AlertMessageResult.BATTERY_EXCEED.alertToCode())
        assertEquals(4, AlertMessageResult.ABNORMAL_TEMP.alertToCode())
        assertEquals(5, AlertMessageResult.NOT_USED.alertToCode())
        assertEquals(6, AlertMessageResult.BLE_CONNECT.alertToCode())
        assertEquals(7, AlertMessageResult.NOT_START_BASAL.alertToCode())
        assertEquals(8, AlertMessageResult.PUMP_STOP_FINISH.alertToCode())
        assertEquals(10, AlertMessageResult.EXTEND_EXPIRED.alertToCode())
        assertEquals(-1, AlertMessageResult.ERROR.alertToCode())
    }

    @Test fun `AlertMessageResult codeToAlertMessageCommand maps codes and default`() {
        assertEquals(AlertMessageResult.INSULIN_LOW, 1.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.EXPIRED_ALERT, 2.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.BATTERY_EXCEED, 3.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.ABNORMAL_TEMP, 4.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.NOT_USED, 5.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.BLE_CONNECT, 6.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.NOT_START_BASAL, 7.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.PUMP_STOP_FINISH, 8.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.EXTEND_EXPIRED, 10.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.ERROR, 0.codeToAlertMessageCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // NoticeMessageResult
    // ---------------------------------------------------------------------------------------------

    @Test fun `NoticeMessageResult commandToCode maps every value`() {
        assertEquals(1, NoticeMessageResult.REMAIN_EXCEED.noticeToCode())
        assertEquals(2, NoticeMessageResult.EXPIRED_NOTICE.noticeToCode())
        assertEquals(3, NoticeMessageResult.INSPECTING.noticeToCode())
        assertEquals(26, NoticeMessageResult.SYNC_TIME.noticeToCode())
        assertEquals(27, NoticeMessageResult.GLUCOSE.noticeToCode())
        assertEquals(-1, NoticeMessageResult.ERROR.noticeToCode())
    }

    @Test fun `NoticeMessageResult codeToNoticeMessageCommand maps codes and default`() {
        assertEquals(NoticeMessageResult.REMAIN_EXCEED, 1.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.EXPIRED_NOTICE, 2.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.INSPECTING, 3.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.SYNC_TIME, 26.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.GLUCOSE, 27.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.ERROR, 0.codeToNoticeMessageCommand())
    }

    // ---------------------------------------------------------------------------------------------
    // Protocol classification
    // ---------------------------------------------------------------------------------------------

    @Test fun `isPatchProtocol true false and default branches`() {
        // representative "patch == true" opcodes
        assertTrue(isPatchProtocol(0x11))
        assertTrue(isPatchProtocol(0x26))
        assertTrue(isPatchProtocol(0x31))
        assertTrue(isPatchProtocol(0x4A))
        assertTrue(isPatchProtocol(0xBB))
        // explicitly listed "false" opcodes
        assertFalse(isPatchProtocol(0x13))
        assertFalse(isPatchProtocol(0x21))
        assertFalse(isPatchProtocol(0x9C))
        // unlisted -> else -> false
        assertFalse(isPatchProtocol(0x00))
        assertFalse(isPatchProtocol(0xFF))
    }

    @Test fun `isBasalProtocol true false and default branches`() {
        assertTrue(isBasalProtocol(0x13))
        assertTrue(isBasalProtocol(0x21))
        assertTrue(isBasalProtocol(0x88))
        assertTrue(isBasalProtocol(0x2D))
        assertFalse(isBasalProtocol(0x11))
        assertFalse(isBasalProtocol(0x24))
        assertFalse(isBasalProtocol(0x00))
    }

    @Test fun `isBolusProtocol true false and default branches`() {
        assertTrue(isBolusProtocol(0x24))
        assertTrue(isBolusProtocol(0x29))
        assertTrue(isBolusProtocol(0x2C))
        assertTrue(isBolusProtocol(0x85))
        assertFalse(isBolusProtocol(0x11))
        assertFalse(isBolusProtocol(0x13))
        assertFalse(isBolusProtocol(0x00))
    }

    // ---------------------------------------------------------------------------------------------
    // createPatchResultModel — one assertion per response branch
    // ---------------------------------------------------------------------------------------------

    @Test fun `patch SetTimeResponse maps to SetTimeResultModel`() {
        assertEquals(SetTimeResultModel(Result.FAILED), createPatchResultModel(SetTimeResponse(ts, patchCmd, 1)))
    }

    @Test fun `patch PatchInformationInquiryResponse maps model`() {
        assertEquals(PatchInformationInquiryModel(Result.SUCCESS, "SN123"), createPatchResultModel(PatchInformationInquiryResponse(ts, patchCmd, 0, "SN123")))
    }

    @Test fun `patch PatchInformationInquiryDetailResponse maps model`() {
        assertEquals(PatchInformationInquiryDetailModel(Result.SUCCESS, "1.2.3", "2024-01-01", "CL-100"), createPatchResultModel(PatchInformationInquiryDetailResponse(ts, patchCmd, 0, "1.2.3", "2024-01-01", "CL-100")))
    }

    @Test fun `patch SafetyCheckResponse maps model`() {
        assertEquals(SafetyCheckResultModel(SafetyCheckResult.INSULIN_DEFICIENCY, 120, 30), createPatchResultModel(SafetyCheckResponse(ts, patchCmd, 1, 120, 30)))
    }

    @Test fun `patch ThresholdSetResponse maps model`() {
        assertEquals(ThresholdSetResultModel(Result.SUCCESS), createPatchResultModel(ThresholdSetResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch CannulaInsertionResponse maps model`() {
        assertEquals(CannulaInsertionResultModel(Result.SUCCESS), createPatchResultModel(CannulaInsertionResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch CannulaInsertionAckResponse maps model`() {
        assertEquals(CannulaInsertionAckResultModel(Result.SUCCESS), createPatchResultModel(CannulaInsertionAckResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch SetInfusionThresholdResponse maps model`() {
        assertEquals(SetInfusionThresholdResultModel(Result.SUCCESS, 2), createPatchResultModel(SetInfusionThresholdResponse(ts, patchCmd, 2, 0)))
    }

    @Test fun `patch SetBuzzModeResponse maps model`() {
        assertEquals(SetBuzzModeResultModel(Result.SUCCESS), createPatchResultModel(SetBuzzModeResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch ClearReportResponse maps to SetAlarmClearResultModel`() {
        assertEquals(SetAlarmClearResultModel(Result.SUCCESS, 3, 4), createPatchResultModel(ClearReportResponse(ts, patchCmd, 0, 3, 4)))
    }

    @Test fun `patch SetExpiryExtendResponse maps to ExtendPatchExpiryResultModel`() {
        assertEquals(ExtendPatchExpiryResultModel(Result.SUCCESS), createPatchResultModel(SetExpiryExtendResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch StopPumpResponse maps model`() {
        assertEquals(StopPumpResultModel(Result.SUCCESS), createPatchResultModel(StopPumpResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch ResumePumpResponse maps model`() {
        assertEquals(ResumePumpResultModel(StopPumpResult.BY_REQ, InfusionModeResult.BASAL, 7), createPatchResultModel(ResumePumpResponse(ts, patchCmd, 0, 1, 7)))
    }

    @Test fun `patch StopPumpReportResponse maps model`() {
        assertEquals(StopPumpReportResultModel(StopPumpResult.INSULIN_DEFICIENCY, InfusionModeResult.IMME_BOLUS, 8, 1.5, 0.5, 25), createPatchResultModel(StopPumpReportResponse(ts, patchCmd, 1, 3, 8, 1.5, 0.5, 25)))
    }

    @Test fun `patch RetrieveInfusionStatusResponse maps model`() {
        assertEquals(InfusionInfoReportResultModel(
                InfusionInfoResult.BY_REQ, 30, 100.0, 1.0, 2.0, PumpStateResult.RUNNING, InfusionModeResult.BASAL, 60, 5.0, 45
            ), createPatchResultModel(
                RetrieveInfusionStatusResponse(ts, patchCmd, 0, 30, 100.0, 1.0, 2.0, 2, 1, 60, 5.0, 45)
            ))
    }

    @Test fun `patch SetApplicationStatusResponse maps model`() {
        assertEquals(SetApplicationStatusResultModel(1), createPatchResultModel(SetApplicationStatusResponse(ts, patchCmd, 1)))
    }

    @Test fun `patch RetrieveAddressResponse maps model`() {
        assertEquals(RetrieveAddressResultModel("AA:BB:CC", "3F"), createPatchResultModel(RetrieveAddressResponse(ts, patchCmd, "AA:BB:CC", "3F")))
    }

    @Test fun `patch SetDiscardResponse maps to DiscardPatchResultModel`() {
        assertEquals(DiscardPatchResultModel(Result.SUCCESS), createPatchResultModel(SetDiscardResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch RecoveryPatchResponse maps to RecoveryPatchReportResultModel`() {
        assertIs<RecoveryPatchReportResultModel>(createPatchResultModel(RecoveryPatchResponse(ts, patchCmd)))
    }

    @Test fun `patch WarningReportResponse resolves AlarmCause`() {
        assertEquals(WarningReportResultModel(AlarmCause.ALARM_WARNING_LOW_INSULIN, 50), createPatchResultModel(WarningReportResponse(ts, patchCmd, 0x01, 50)))
    }

    @Test fun `patch WarningReportResponse unknown cause maps to ALARM_UNKNOWN`() {
        assertEquals(WarningReportResultModel(AlarmCause.ALARM_UNKNOWN, 0), createPatchResultModel(WarningReportResponse(ts, patchCmd, 0x7F, 0)))
    }

    @Test fun `patch AlertReportResponse resolves AlarmCause`() {
        assertEquals(AlertReportResultModel(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, 60), createPatchResultModel(AlertReportResponse(ts, patchCmd, 0x01, 60)))
    }

    @Test fun `patch NoticeReportResponse resolves AlarmCause`() {
        assertEquals(NoticeReportResultModel(AlarmCause.ALARM_NOTICE_LOW_INSULIN, 70), createPatchResultModel(NoticeReportResponse(ts, patchCmd, 0x01, 70)))
    }

    @Test fun `patch AppAuthRptResponse maps model`() {
        assertEquals(AppAuthAckReportResultModel(5), createPatchResultModel(AppAuthRptResponse(ts, patchCmd, 5)))
    }

    @Test fun `patch AdditionalPrimingResponse maps model`() {
        assertEquals(AdditionalPrimingResultModel(Result.SUCCESS), createPatchResultModel(AdditionalPrimingResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch SetThresholdNoticeResponse maps model`() {
        assertEquals(SetThresholdNoticeResultModel(1, Result.SUCCESS), createPatchResultModel(SetThresholdNoticeResponse(ts, patchCmd, 0, 1)))
    }

    @Test fun `patch SetAlertAlarmModelResponse maps to AlertAlarmSetResultModel`() {
        assertEquals(AlertAlarmSetResultModel(Result.SUCCESS), createPatchResultModel(SetAlertAlarmModelResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch AppAuthAckRptResponse maps to AppAuthAckResultModel`() {
        assertEquals(AppAuthAckResultModel(Result.SUCCESS), createPatchResultModel(AppAuthAckRptResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch AppAlarmOffResponse maps to AppAlarmClearResultModel`() {
        assertEquals(AppAlarmClearResultModel(Result.SUCCESS), createPatchResultModel(AppAlarmOffResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch RetrieveOperationInfoResponse maps model`() {
        assertEquals(RetrieveOperationInfoResultModel(2, 10, 100, 5, 30, 50.0), createPatchResultModel(RetrieveOperationInfoResponse(ts, patchCmd, 2, 10, 100, 5, 30, 50.0)))
    }

    @Test fun `patch CheckBuzzResponse maps to AppBuzzResultModel`() {
        assertEquals(AppBuzzResultModel(Result.SUCCESS), createPatchResultModel(CheckBuzzResponse(ts, patchCmd, 0)))
    }

    @Test fun `patch unrecognised response type returns null`() {
        assertNull(createPatchResultModel(SetInitializeResponse(ts, patchCmd, 1)))
    }

    @Test fun `patch non-patch command returns null even for known type`() {
        assertNull(createPatchResultModel(SetTimeResponse(ts, basalCmd, 0)))
    }

    // ---------------------------------------------------------------------------------------------
    // createBasalResultModel
    // ---------------------------------------------------------------------------------------------

    @Test fun `basal SetBasalProgramResponse maps model`() {
        assertEquals(SetBasalProgramResultModel(SetBasalProgramResult.SUCCESS), createBasalResultModel(SetBasalProgramResponse(ts, basalCmd, 0)))
    }

    @Test fun `basal SetBasalProgramAdditionalResponse maps model`() {
        assertEquals(SetBasalProgramAdditionalResultModel(SetBasalProgramResult.INSULIN_DEFICIENCY), createBasalResultModel(SetBasalProgramAdditionalResponse(ts, basalCmd, 1)))
    }

    @Test fun `basal UpdateBasalProgramResponse maps model`() {
        assertEquals(UpdateBasalProgramResultModel(SetBasalProgramResult.SUCCESS), createBasalResultModel(UpdateBasalProgramResponse(ts, basalCmd, 0)))
    }

    @Test fun `basal UpdateBasalProgramAdditionalResponse maps model`() {
        assertEquals(UpdateBasalProgramAdditionalResultModel(SetBasalProgramResult.SUCCESS), createBasalResultModel(UpdateBasalProgramAdditionalResponse(ts, basalCmd, 0)))
    }

    @Test fun `basal StartTempBasalProgramResponse maps model`() {
        assertEquals(StartTempBasalProgramResultModel(SetBasalProgramResult.EXCEED_LIMIT), createBasalResultModel(StartTempBasalProgramResponse(ts, basalCmd, 20)))
    }

    @Test fun `basal CancelTempBasalProgramResponse maps model`() {
        assertEquals(CancelTempBasalProgramResultModel(Result.SUCCESS), createBasalResultModel(CancelTempBasalProgramResponse(ts, basalCmd, 0)))
    }

    @Test fun `basal StartBasalProgramResponse maps to StartBasalProgramResultModel`() {
        assertIs<StartBasalProgramResultModel>(createBasalResultModel(StartBasalProgramResponse(ts, basalCmd)))
    }

    @Test fun `basal ResumeBasalProgramResponse maps model`() {
        assertEquals(BasalInfusionResumeResultModel(1, 2.5, 30, 100.0), createBasalResultModel(ResumeBasalProgramResponse(ts, basalCmd, 1, 2.5, 30, 100.0)))
    }

    @Test fun `basal unrecognised response type returns null`() {
        assertNull(createBasalResultModel(SetInitializeResponse(ts, basalCmd, 1)))
    }

    @Test fun `basal non-basal command returns null even for known type`() {
        assertNull(createBasalResultModel(SetBasalProgramResponse(ts, patchCmd, 0)))
    }

    // ---------------------------------------------------------------------------------------------
    // createBolusResultModel
    // ---------------------------------------------------------------------------------------------

    @Test fun `bolus StartImmeBolusResponse maps model`() {
        assertEquals(StartImmeBolusResultModel(SetBolusProgramResult.SUCCESS, 11, 60, 99.0), createBolusResultModel(StartImmeBolusResponse(ts, bolusCmd, 0, 11, 60, 99.0)))
    }

    @Test fun `bolus CancelImmeBolusResponse maps model`() {
        assertEquals(CancelImmeBolusResultModel(Result.SUCCESS, 50.0, 2.0), createBolusResultModel(CancelImmeBolusResponse(ts, bolusCmd, 0, 50.0, 2.0)))
    }

    @Test fun `bolus StartExtendBolusResponse maps model`() {
        assertEquals(StartExtendBolusResultModel(SetBolusProgramResult.SUCCESS, 120), createBolusResultModel(StartExtendBolusResponse(ts, bolusCmd, 0, 120)))
    }

    @Test fun `bolus CancelExtendBolusResponse maps model`() {
        assertEquals(CancelExtendBolusResultModel(Result.SUCCESS, 1.0), createBolusResultModel(CancelExtendBolusResponse(ts, bolusCmd, 0, 1.0)))
    }

    @Test fun `bolus DelayExtendBolusResponse maps model`() {
        assertEquals(DelayExtendBolusReportResultModel(3.0, 90), createBolusResultModel(DelayExtendBolusResponse(ts, bolusCmd, 3.0, 90)))
    }

    @Test fun `bolus unrecognised response type returns null`() {
        assertNull(createBolusResultModel(SetInitializeResponse(ts, bolusCmd, 1)))
    }

    @Test fun `bolus non-bolus command returns null even for known type`() {
        assertNull(createBolusResultModel(StartImmeBolusResponse(ts, patchCmd, 0, 1, 60, 99.0)))
    }

    // ---------------------------------------------------------------------------------------------
    // Result-model DTOs not produced by any create* dispatcher (constructor coverage)
    // ---------------------------------------------------------------------------------------------

    @Test fun `standalone result-model DTOs construct correctly`() {
        assertEquals(7, ProtocolFailedAlarmMode(alarmId = 42L, cause = 7).cause)
        assertEquals(40.0, FinishPulseReportResultModel(InfusionModeResult.EXTEND_BOLUS, 3, 10, 2, 15, 40.0).remains)
        assertEquals(SetBasalProgramResult.SUCCESS, SetBasalProgramResultModel(SetBasalProgramResult.SUCCESS).result)
        assertEquals(SetBasalProgramResult.EXPIRED, StartTempBasalProgramResultModel(SetBasalProgramResult.EXPIRED).result)
    }

    // ---------------------------------------------------------------------------------------------
    // Request DTO construction
    // ---------------------------------------------------------------------------------------------

    @Test fun `simple request DTOs carry their fields`() {
        assertEquals(2, SetTimeRequest("2024-01-01T00:00:00", 100, 1, 2).aidMode)
        assertTrue(SetBuzzModeRequest(true).isOn)
        assertFalse(ThresholdSetRequest(100, 116, 2.5, 15.0, false).buzzUse)
        assertEquals(3, SetAlertAlarmModeRequest(3).mode)
        assertEquals(24, SetExpiryExtendRequest(24).extendHour)
        assertEquals(30, StopPumpRequest(30, 4).expectMinutes)
        assertEquals(7, ResumePumpRequest(1, 7).causeId)
        assertEquals(5, StopPumpRptAckRequest(5).subId)
        assertEquals(12.5, SetThresholdInfusionMaxSpeedRequest(12.5).value)
        assertEquals(2, SetThresholdNoticeRequest(50, 2).type)
        assertEquals(20.0, SetThresholdInfusionMaxDoseRequest(20.0).value)
        assertEquals(1, RetrieveInfusionStatusRequest(1).inquiryType)
        assertEquals(6, SetApplicationStatusRequest(true, 6).infusionStopHour)
        assertEquals(9, SetAlarmClearRequest(0, 9).causeId)
        assertTrue(SetInitializeRequest(true).mode)
        assertEquals(0x0A.toByte(), RetrieveAddressRequest(0x0A.toByte()).key)
    }

    @Test fun `basal request DTOs carry their segments`() {
        val segments = listOf(CarelevoBasalSegment(0, 0, 1.5), CarelevoBasalSegment(1, 30, 2.0))
        assertEquals(segments, SetBasalProgramRequest(2, segments).segmentList)
        assertEquals(1, SetBasalProgramAdditionalRequest(1, 2, segments).msgNumber)
        assertEquals(3, SetBasalProgramRequestV2(3, segments).seqNo)
        assertEquals(2, UpdateBasalProgramRequest(2, segments).totalBasalSegmentCnt)
        assertEquals(2, UpdateBasalProgramAdditionalRequest(1, 2, segments).segmentCnt)
    }

    @Test fun `temp-basal and bolus request DTOs carry their fields`() {
        assertEquals(1.5, StartTempBasalProgramByUnitRequest(1.5, 1, 30).infusionUnit)
        assertEquals(150, StartTempBasalProgramByPercentRequest(150, 2, 0).infusionPercent)
        assertEquals(3.5, StartImmeBolusRequest(7, 3.5).volume)
        assertEquals(1, StartExtendBolusRequest(4.0, 1.0, 1, 30).hour)
    }
}
