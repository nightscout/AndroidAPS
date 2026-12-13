package app.aaps.pump.carelevo.domain.model.bt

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
import app.aaps.pump.carelevo.domain.type.AlarmType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure-logic coverage for the Carelevo BT result layer:
 *  - the enum companion parse/encode factories in CarelevoBtEnums.kt
 *  - the response -> result-model dispatch factories in CarelevoBtModel.kt
 *  - the protocol classifiers in CarelevoProtocolChecker.kt
 * Everything under test is plain, mockable JVM logic (no Android, no coroutines).
 */
internal class CarelevoBtResultTest {

    private companion object {

        const val TS = 1_000L

        // Command opcodes chosen so the dispatch guards resolve to the intended protocol family.
        const val PATCH = 0x11   // isPatchProtocol == true
        const val BASAL = 0x13   // isBasalProtocol == true
        const val BOLUS = 0x24   // isBolusProtocol == true
    }

    // region Result enum ---------------------------------------------------------------------------

    @Test fun `Result codeToResultCommand maps known codes`() {
        assertEquals(Result.SUCCESS, 0.codeToResultCommand())
        assertEquals(Result.FAILED, 1.codeToResultCommand())
    }

    @Test fun `Result codeToResultCommand falls back to FAILED for unknown`() {
        assertEquals(Result.FAILED, 2.codeToResultCommand())
        assertEquals(Result.FAILED, (-1).codeToResultCommand())
    }

    @Test fun `Result commandToCode encodes both members`() {
        assertEquals(0, Result.SUCCESS.resultToCode())
        assertEquals(1, Result.FAILED.resultToCode())
    }

    // endregion

    // region SafetyCheckResult enum ----------------------------------------------------------------

    @Test fun `SafetyCheckResult codeToSafetyCheckCommand maps every known code`() {
        assertEquals(SafetyCheckResult.SUCCESS, 0.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.INSULIN_DEFICIENCY, 1.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.EXPIRED, 2.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.LOW_VOLTAGE, 3.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.PATCH_ERROR, 11.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.PUMP_ERROR, 12.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.REP_REQUEST, 4.codeToSafetyCheckCommand())
        assertEquals(SafetyCheckResult.REP_REQUEST1, 18.codeToSafetyCheckCommand())
    }

    @Test fun `SafetyCheckResult codeToSafetyCheckCommand unknown is FAILED`() {
        assertEquals(SafetyCheckResult.FAILED, 99.codeToSafetyCheckCommand())
    }

    @Test fun `SafetyCheckResult commandToCode encodes every member`() {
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

    // endregion

    // region SetBasalProgramResult enum ------------------------------------------------------------

    @Test fun `SetBasalProgramResult codeToSetBasalProgramCommand maps every known code`() {
        assertEquals(SetBasalProgramResult.SUCCESS, 0.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.INSULIN_DEFICIENCY, 1.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.EXPIRED, 2.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.LOW_VOLTAGE, 3.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.ABNORMAL_TEMP, 4.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.PUMP_ERROR, 12.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.ABNORMAL_PROGRAM, 19.codeToSetBasalProgramCommand())
        assertEquals(SetBasalProgramResult.EXCEED_LIMIT, 20.codeToSetBasalProgramCommand())
    }

    @Test fun `SetBasalProgramResult codeToSetBasalProgramCommand unknown is FAILED`() {
        assertEquals(SetBasalProgramResult.FAILED, 255.codeToSetBasalProgramCommand())
    }

    @Test fun `SetBasalProgramResult commandToCode encodes every member`() {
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

    // endregion

    // region SetBolusProgramResult enum ------------------------------------------------------------

    @Test fun `SetBolusProgramResult codeToSetBolusProgramCommand maps every known code`() {
        assertEquals(SetBolusProgramResult.SUCCESS, 0.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.INSULIN_DEFICIENCY, 1.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.EXPIRED, 2.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.LOW_VOLTAGE, 3.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.ABNORMAL_TEMP, 4.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.PUMP_ERROR, 12.codeToSetBolusProgramCommand())
        assertEquals(SetBolusProgramResult.EXCEED_LIMIT, 20.codeToSetBolusProgramCommand())
    }

    @Test fun `SetBolusProgramResult codeToSetBolusProgramCommand unknown is FAILED`() {
        assertEquals(SetBolusProgramResult.FAILED, 7.codeToSetBolusProgramCommand())
    }

    @Test fun `SetBolusProgramResult commandToCode encodes every member`() {
        assertEquals(0, SetBolusProgramResult.SUCCESS.setBolusToCode())
        assertEquals(1, SetBolusProgramResult.INSULIN_DEFICIENCY.setBolusToCode())
        assertEquals(2, SetBolusProgramResult.EXPIRED.setBolusToCode())
        assertEquals(3, SetBolusProgramResult.LOW_VOLTAGE.setBolusToCode())
        assertEquals(4, SetBolusProgramResult.ABNORMAL_TEMP.setBolusToCode())
        assertEquals(12, SetBolusProgramResult.PUMP_ERROR.setBolusToCode())
        assertEquals(20, SetBolusProgramResult.EXCEED_LIMIT.setBolusToCode())
        assertEquals(-1, SetBolusProgramResult.FAILED.setBolusToCode())
    }

    // endregion

    // region StopPumpResult enum -------------------------------------------------------------------

    @Test fun `StopPumpResult codeToStopPumpCommand maps every known code`() {
        assertEquals(StopPumpResult.BY_REQ, 0.codeToStopPumpCommand())
        assertEquals(StopPumpResult.INSULIN_DEFICIENCY, 1.codeToStopPumpCommand())
        assertEquals(StopPumpResult.ABNORMAL_PUMP, 2.codeToStopPumpCommand())
        assertEquals(StopPumpResult.LOW_VOLTAGE, 3.codeToStopPumpCommand())
        assertEquals(StopPumpResult.ABNORMAL_TEMP, 4.codeToStopPumpCommand())
        assertEquals(StopPumpResult.NOT_USED, 5.codeToStopPumpCommand())
        assertEquals(StopPumpResult.PUMP_ERROR, 12.codeToStopPumpCommand())
        assertEquals(StopPumpResult.BY_LGS, 29.codeToStopPumpCommand())
    }

    @Test fun `StopPumpResult codeToStopPumpCommand unknown is ERROR`() {
        assertEquals(StopPumpResult.ERROR, 77.codeToStopPumpCommand())
    }

    @Test fun `StopPumpResult commandToCode encodes every member`() {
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

    // endregion

    // region InfusionModeResult enum ---------------------------------------------------------------

    @Test fun `InfusionModeResult codeToInfusionModeCommand maps every known code`() {
        assertEquals(InfusionModeResult.BASAL, 1.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.TEMP_BASAL, 2.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.IMME_BOLUS, 3.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.EXTEND_IMME_BOLUS, 4.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.EXTEND_BOLUS, 5.codeToInfusionModeCommand())
    }

    @Test fun `InfusionModeResult codeToInfusionModeCommand unknown is ERROR`() {
        assertEquals(InfusionModeResult.ERROR, 0.codeToInfusionModeCommand())
        assertEquals(InfusionModeResult.ERROR, 6.codeToInfusionModeCommand())
    }

    @Test fun `InfusionModeResult commandToCode encodes every member`() {
        assertEquals(1, InfusionModeResult.BASAL.infusionModeToCode())
        assertEquals(2, InfusionModeResult.TEMP_BASAL.infusionModeToCode())
        assertEquals(3, InfusionModeResult.IMME_BOLUS.infusionModeToCode())
        assertEquals(4, InfusionModeResult.EXTEND_IMME_BOLUS.infusionModeToCode())
        assertEquals(5, InfusionModeResult.EXTEND_BOLUS.infusionModeToCode())
        assertEquals(-1, InfusionModeResult.ERROR.infusionModeToCode())
    }

    // endregion

    // region InfusionInfoResult enum ---------------------------------------------------------------

    @Test fun `InfusionInfoResult codeToInfusionInfoCommand maps every known code`() {
        assertEquals(InfusionInfoResult.BY_REQ, 0.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_REMAIN_REQ, 1.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_30MIN_RPT, 2.codeToInfusionInfoCommand())
        assertEquals(InfusionInfoResult.BY_RECONNECT, 3.codeToInfusionInfoCommand())
    }

    @Test fun `InfusionInfoResult codeToInfusionInfoCommand unknown is ERROR`() {
        assertEquals(InfusionInfoResult.ERROR, 9.codeToInfusionInfoCommand())
    }

    @Test fun `InfusionInfoResult commandToCode encodes every member`() {
        assertEquals(0, InfusionInfoResult.BY_REQ.infusionInfoToCode())
        assertEquals(1, InfusionInfoResult.BY_REMAIN_REQ.infusionInfoToCode())
        assertEquals(2, InfusionInfoResult.BY_30MIN_RPT.infusionInfoToCode())
        assertEquals(3, InfusionInfoResult.BY_RECONNECT.infusionInfoToCode())
        assertEquals(-1, InfusionInfoResult.ERROR.infusionInfoToCode())
    }

    // endregion

    // region PumpStateResult enum ------------------------------------------------------------------

    @Test fun `PumpStateResult codeToPumpStateCommand maps every known code`() {
        assertEquals(PumpStateResult.READY, 0.codeToPumpStateCommand())
        assertEquals(PumpStateResult.PRIMING, 1.codeToPumpStateCommand())
        assertEquals(PumpStateResult.RUNNING, 2.codeToPumpStateCommand())
    }

    @Test fun `PumpStateResult codeToPumpStateCommand unknown or null is ERROR`() {
        assertEquals(PumpStateResult.ERROR, 3.codeToPumpStateCommand())
        val nullCode: Int? = null
        assertEquals(PumpStateResult.ERROR, nullCode.codeToPumpStateCommand())
    }

    @Test fun `PumpStateResult commandToCode encodes every member`() {
        assertEquals(0, PumpStateResult.READY.pumpStateToCode())
        assertEquals(1, PumpStateResult.PRIMING.pumpStateToCode())
        assertEquals(2, PumpStateResult.RUNNING.pumpStateToCode())
        assertEquals(3, PumpStateResult.ERROR.pumpStateToCode())
    }

    // endregion

    // region WarningMessageResult enum -------------------------------------------------------------

    @Test fun `WarningMessageResult codeToWarningMessageCommand maps every known code`() {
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
    }

    @Test fun `WarningMessageResult codeToWarningMessageCommand unknown is ERROR`() {
        assertEquals(WarningMessageResult.ERROR, 50.codeToWarningMessageCommand())
    }

    @Test fun `WarningMessageResult commandToCode encodes every member`() {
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

    // endregion

    // region AlertMessageResult enum ---------------------------------------------------------------

    @Test fun `AlertMessageResult codeToAlertMessageCommand maps every known code`() {
        assertEquals(AlertMessageResult.INSULIN_LOW, 1.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.EXPIRED_ALERT, 2.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.BATTERY_EXCEED, 3.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.ABNORMAL_TEMP, 4.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.NOT_USED, 5.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.BLE_CONNECT, 6.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.NOT_START_BASAL, 7.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.PUMP_STOP_FINISH, 8.codeToAlertMessageCommand())
        assertEquals(AlertMessageResult.EXTEND_EXPIRED, 10.codeToAlertMessageCommand())
    }

    @Test fun `AlertMessageResult codeToAlertMessageCommand unknown is ERROR`() {
        assertEquals(AlertMessageResult.ERROR, 42.codeToAlertMessageCommand())
    }

    @Test fun `AlertMessageResult commandToCode encodes every member`() {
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

    // endregion

    // region NoticeMessageResult enum --------------------------------------------------------------

    @Test fun `NoticeMessageResult codeToNoticeMessageCommand maps every known code`() {
        assertEquals(NoticeMessageResult.REMAIN_EXCEED, 1.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.EXPIRED_NOTICE, 2.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.INSPECTING, 3.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.SYNC_TIME, 26.codeToNoticeMessageCommand())
        assertEquals(NoticeMessageResult.GLUCOSE, 27.codeToNoticeMessageCommand())
    }

    @Test fun `NoticeMessageResult codeToNoticeMessageCommand unknown is ERROR`() {
        assertEquals(NoticeMessageResult.ERROR, 4.codeToNoticeMessageCommand())
    }

    @Test fun `NoticeMessageResult commandToCode encodes every member`() {
        assertEquals(1, NoticeMessageResult.REMAIN_EXCEED.noticeToCode())
        assertEquals(2, NoticeMessageResult.EXPIRED_NOTICE.noticeToCode())
        assertEquals(3, NoticeMessageResult.INSPECTING.noticeToCode())
        assertEquals(26, NoticeMessageResult.SYNC_TIME.noticeToCode())
        assertEquals(27, NoticeMessageResult.GLUCOSE.noticeToCode())
        assertEquals(-1, NoticeMessageResult.ERROR.noticeToCode())
    }

    // endregion

    // region AlarmCause.fromTypeAndCode (used by the report result models) -------------------------

    @Test fun `fromTypeAndCode resolves per-tier codes`() {
        assertEquals(AlarmCause.ALARM_WARNING_LOW_INSULIN, AlarmCause.fromTypeAndCode(AlarmType.WARNING, 0x01))
        assertEquals(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, AlarmCause.fromTypeAndCode(AlarmType.ALERT, 0x01))
        assertEquals(AlarmCause.ALARM_NOTICE_LOW_INSULIN, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 0x01))
    }

    @Test fun `fromTypeAndCode distinguishes shared code by value`() {
        assertEquals(AlarmCause.ALARM_NOTICE_LGS_FINISHED_DISCONNECTED_PATCH_OR_CGM, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 100, 1))
        assertEquals(AlarmCause.ALARM_NOTICE_LGS_FINISHED_HIGH_BG, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 100, 5))
        // No value -> the value-less LGS-finished catch-all entry.
        assertEquals(AlarmCause.ALARM_NOTICE_LGS_FINISHED_UNKNOWN, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 100))
    }

    @Test fun `fromTypeAndCode returns ALARM_UNKNOWN for unmatched input`() {
        assertEquals(AlarmCause.ALARM_UNKNOWN, AlarmCause.fromTypeAndCode(AlarmType.WARNING, 0x7F))
        assertEquals(AlarmCause.ALARM_UNKNOWN, AlarmCause.fromTypeAndCode(AlarmType.UNKNOWN_TYPE, null))
    }

    /**
     * Callers pass the wire value byte for every alarm, not only for the codes that need it, so a cause
     * whose entry declares no value has to ignore it. Without the fallback this returned ALARM_UNKNOWN for
     * every ordinary alarm as soon as the value was passed through.
     */
    @Test fun `fromTypeAndCode ignores the value for causes that do not use it`() {
        assertEquals(AlarmCause.ALARM_WARNING_LOW_INSULIN, AlarmCause.fromTypeAndCode(AlarmType.WARNING, 0x01, 7))
        assertEquals(AlarmCause.ALARM_ALERT_LOW_BATTERY, AlarmCause.fromTypeAndCode(AlarmType.ALERT, 0x03, 0))
        assertEquals(AlarmCause.ALARM_NOTICE_PATCH_EXPIRED, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 0x02, 42))
    }

    /** An unexpected value on a shared code is still an LGS-finished event, just an unnamed reason. */
    @Test fun `fromTypeAndCode falls back to the catch-all for an unknown value on a shared code`() {
        assertEquals(AlarmCause.ALARM_NOTICE_LGS_FINISHED_UNKNOWN, AlarmCause.fromTypeAndCode(AlarmType.NOTICE, 100, 9))
    }

    // endregion

    // region createPatchResultModel dispatch -------------------------------------------------------

    @Test fun `patch dispatch - SetTime`() {
        val m = createPatchResultModel(SetTimeResponse(TS, PATCH, result = 0))
        assertIs<SetTimeResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - PatchInformationInquiry`() {
        val m = createPatchResultModel(PatchInformationInquiryResponse(TS, PATCH, result = 1, serialNum = "SN-9"))
        assertIs<PatchInformationInquiryModel>(m)
        assertEquals(Result.FAILED, m.result)
        assertEquals("SN-9", m.serialNum)
    }

    @Test fun `patch dispatch - PatchInformationInquiryDetail`() {
        val m = createPatchResultModel(
            PatchInformationInquiryDetailResponse(TS, PATCH, result = 0, firmVersion = "1.2.3", bootDateTime = "2026", modelName = "CL")
        )
        assertIs<PatchInformationInquiryDetailModel>(m)
        assertEquals(Result.SUCCESS, m.result)
        assertEquals("1.2.3", m.firmwareVer)
        assertEquals("2026", m.bootDateTime)
        assertEquals("CL", m.modelName)
    }

    @Test fun `patch dispatch - SafetyCheck`() {
        val m = createPatchResultModel(SafetyCheckResponse(TS, PATCH, result = 1, volume = 300, durationSeconds = 42))
        assertIs<SafetyCheckResultModel>(m)
        assertEquals(SafetyCheckResult.INSULIN_DEFICIENCY, m.result)
        assertEquals(300, m.volume)
        assertEquals(42, m.durationSeconds)
    }

    @Test fun `patch dispatch - ThresholdSet`() {
        val m = createPatchResultModel(ThresholdSetResponse(TS, PATCH, result = 0))
        assertIs<ThresholdSetResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - CannulaInsertion`() {
        val m = createPatchResultModel(CannulaInsertionResponse(TS, PATCH, result = 0))
        assertIs<CannulaInsertionResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - CannulaInsertionAck`() {
        val m = createPatchResultModel(CannulaInsertionAckResponse(TS, PATCH, result = 1))
        assertIs<CannulaInsertionAckResultModel>(m)
        assertEquals(Result.FAILED, m.result)
    }

    @Test fun `patch dispatch - SetInfusionThreshold`() {
        val m = createPatchResultModel(SetInfusionThresholdResponse(TS, PATCH, type = 7, result = 0))
        assertIs<SetInfusionThresholdResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
        assertEquals(7, m.type)
    }

    @Test fun `patch dispatch - SetBuzzMode`() {
        val m = createPatchResultModel(SetBuzzModeResponse(TS, PATCH, result = 0))
        assertIs<SetBuzzModeResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - ClearReport to SetAlarmClear`() {
        val m = createPatchResultModel(ClearReportResponse(TS, PATCH, result = 0, subId = 2, cause = 5))
        assertIs<SetAlarmClearResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
        assertEquals(2, m.subId)
        assertEquals(5, m.cause)
    }

    @Test fun `patch dispatch - SetExpiryExtend`() {
        val m = createPatchResultModel(SetExpiryExtendResponse(TS, PATCH, result = 0))
        assertIs<ExtendPatchExpiryResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - StopPump`() {
        val m = createPatchResultModel(StopPumpResponse(TS, PATCH, result = 0))
        assertIs<StopPumpResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - ResumePump maps stop-pump result and mode`() {
        val m = createPatchResultModel(ResumePumpResponse(TS, PATCH, result = 29, mode = 1, causeId = 4))
        assertIs<ResumePumpResultModel>(m)
        assertEquals(StopPumpResult.BY_LGS, m.result)
        assertEquals(InfusionModeResult.BASAL, m.mode)
        assertEquals(4, m.subId)
    }

    @Test fun `patch dispatch - StopPumpReport maps renamed amount fields`() {
        val m = createPatchResultModel(
            StopPumpReportResponse(
                TS, PATCH, result = 0, mode = 3, causeId = 12,
                infusedBolusAmount = 1.5, unInfusedExtendBolusAmount = 0.4, temperature = 25
            )
        )
        assertIs<StopPumpReportResultModel>(m)
        assertEquals(StopPumpResult.BY_REQ, m.result)
        assertEquals(InfusionModeResult.IMME_BOLUS, m.mode)
        assertEquals(12, m.subId)
        assertEquals(1.5, m.infusedBolusInfusionAmount)
        assertEquals(0.4, m.infusedBasalInfusionAmount)
        assertEquals(25, m.temperature)
    }

    @Test fun `patch dispatch - RetrieveInfusionStatus maps enums and passthroughs`() {
        val m = createPatchResultModel(
            RetrieveInfusionStatusResponse(
                TS, PATCH, subId = 2, runningMinutes = 60, remains = 120.0,
                infusedTotalBasalAmount = 10.0, infusedTotalBolusAmount = 5.0,
                pumpState = 2, mode = 5, infusedSetMinutes = 30,
                currentInfusedProgramVolume = 2.5, realInfusedTime = 15
            )
        )
        assertIs<InfusionInfoReportResultModel>(m)
        assertEquals(InfusionInfoResult.BY_30MIN_RPT, m.subId)
        assertEquals(PumpStateResult.RUNNING, m.pumpState)
        assertEquals(InfusionModeResult.EXTEND_BOLUS, m.mode)
        assertEquals(60, m.runningMinutes)
        assertEquals(120.0, m.remains)
        assertEquals(10.0, m.infusedTotalBasalAmount)
        assertEquals(5.0, m.infusedTotalBolusAmount)
        assertEquals(30, m.infuseSetMinutes)
        assertEquals(2.5, m.currentInfusedProgramVolume)
        assertEquals(15, m.realInfusedTime)
    }

    @Test fun `patch dispatch - SetApplicationStatus`() {
        val m = createPatchResultModel(SetApplicationStatusResponse(TS, PATCH, status = 3))
        assertIs<SetApplicationStatusResultModel>(m)
        assertEquals(3, m.status)
    }

    @Test fun `patch dispatch - RetrieveAddress`() {
        val m = createPatchResultModel(RetrieveAddressResponse(TS, PATCH, address = "AA:BB", checkSum = "CS"))
        assertIs<RetrieveAddressResultModel>(m)
        assertEquals("AA:BB", m.address)
        assertEquals("CS", m.checkSum)
    }

    @Test fun `patch dispatch - SetDiscard`() {
        val m = createPatchResultModel(SetDiscardResponse(TS, PATCH, result = 0))
        assertIs<DiscardPatchResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - RecoveryPatch`() {
        val m = createPatchResultModel(RecoveryPatchResponse(TS, PATCH))
        assertIs<RecoveryPatchReportResultModel>(m)
    }

    @Test fun `patch dispatch - WarningReport maps cause via AlarmCause`() {
        val m = createPatchResultModel(WarningReportResponse(TS, PATCH, cause = 0x01, value = 50))
        assertIs<WarningReportResultModel>(m)
        assertEquals(AlarmCause.ALARM_WARNING_LOW_INSULIN, m.cause)
        assertEquals(50, m.value)
    }

    @Test fun `patch dispatch - AlertReport maps cause via AlarmCause`() {
        val m = createPatchResultModel(AlertReportResponse(TS, PATCH, cause = 0x02, value = 7))
        assertIs<AlertReportResultModel>(m)
        assertEquals(AlarmCause.ALARM_ALERT_PATCH_EXPIRED_PHASE_2, m.cause)
        assertEquals(7, m.value)
    }

    @Test fun `patch dispatch - NoticeReport maps cause via AlarmCause`() {
        val m = createPatchResultModel(NoticeReportResponse(TS, PATCH, cause = 0x02, value = 3))
        assertIs<NoticeReportResultModel>(m)
        assertEquals(AlarmCause.ALARM_NOTICE_PATCH_EXPIRED, m.cause)
        assertEquals(3, m.value)
    }

    @Test fun `patch dispatch - AppAuthRpt`() {
        val m = createPatchResultModel(AppAuthRptResponse(TS, PATCH, value = 88))
        assertIs<AppAuthAckReportResultModel>(m)
        assertEquals(88, m.value)
    }

    @Test fun `patch dispatch - AdditionalPriming`() {
        val m = createPatchResultModel(AdditionalPrimingResponse(TS, PATCH, result = 1))
        assertIs<AdditionalPrimingResultModel>(m)
        assertEquals(Result.FAILED, m.result)
    }

    @Test fun `patch dispatch - SetThresholdNotice`() {
        val m = createPatchResultModel(SetThresholdNoticeResponse(TS, PATCH, result = 0, type = 4))
        assertIs<SetThresholdNoticeResultModel>(m)
        assertEquals(4, m.type)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - SetAlertAlarmModel`() {
        val m = createPatchResultModel(SetAlertAlarmModelResponse(TS, PATCH, result = 0))
        assertIs<AlertAlarmSetResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - AppAuthAckRpt`() {
        val m = createPatchResultModel(AppAuthAckRptResponse(TS, PATCH, result = 0))
        assertIs<AppAuthAckResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch - AppAlarmOff`() {
        val m = createPatchResultModel(AppAlarmOffResponse(TS, PATCH, result = 1))
        assertIs<AppAlarmClearResultModel>(m)
        assertEquals(Result.FAILED, m.result)
    }

    @Test fun `patch dispatch - RetrieveOperationInfo passthrough`() {
        val m = createPatchResultModel(
            RetrieveOperationInfoResponse(TS, PATCH, mode = 2, pulseCnt = 10, totalNo = 100, count = 5, useMinutes = 33, remains = 77.5)
        )
        assertIs<RetrieveOperationInfoResultModel>(m)
        assertEquals(2, m.mode)
        assertEquals(10, m.pulseCnt)
        assertEquals(100, m.totalNo)
        assertEquals(5, m.count)
        assertEquals(33, m.useMinutes)
        assertEquals(77.5, m.remains)
    }

    @Test fun `patch dispatch - CheckBuzz to AppBuzz`() {
        val m = createPatchResultModel(CheckBuzzResponse(TS, PATCH, result = 0))
        assertIs<AppBuzzResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `patch dispatch returns null when command is not a patch protocol`() {
        assertNull(createPatchResultModel(SetTimeResponse(TS, BASAL, result = 0)))
    }

    @Test fun `patch dispatch returns null for an unhandled response type`() {
        // A bolus response carried under a patch opcode matches no patch branch -> null.
        assertNull(createPatchResultModel(StartExtendBolusResponse(TS, PATCH, result = 0, expectedTime = 5)))
    }

    // endregion

    // region createBasalResultModel dispatch -------------------------------------------------------

    @Test fun `basal dispatch - SetBasalProgram`() {
        val m = createBasalResultModel(SetBasalProgramResponse(TS, BASAL, result = 20))
        assertIs<SetBasalProgramResultModel>(m)
        assertEquals(SetBasalProgramResult.EXCEED_LIMIT, m.result)
    }

    @Test fun `basal dispatch - SetBasalProgramAdditional`() {
        val m = createBasalResultModel(SetBasalProgramAdditionalResponse(TS, BASAL, result = 0))
        assertIs<SetBasalProgramAdditionalResultModel>(m)
        assertEquals(SetBasalProgramResult.SUCCESS, m.result)
    }

    @Test fun `basal dispatch - UpdateBasalProgram`() {
        val m = createBasalResultModel(UpdateBasalProgramResponse(TS, BASAL, result = 1))
        assertIs<UpdateBasalProgramResultModel>(m)
        assertEquals(SetBasalProgramResult.INSULIN_DEFICIENCY, m.result)
    }

    @Test fun `basal dispatch - UpdateBasalProgramAdditional`() {
        val m = createBasalResultModel(UpdateBasalProgramAdditionalResponse(TS, BASAL, result = 12))
        assertIs<UpdateBasalProgramAdditionalResultModel>(m)
        assertEquals(SetBasalProgramResult.PUMP_ERROR, m.result)
    }

    @Test fun `basal dispatch - StartTempBasalProgram`() {
        val m = createBasalResultModel(StartTempBasalProgramResponse(TS, BASAL, result = 19))
        assertIs<StartTempBasalProgramResultModel>(m)
        assertEquals(SetBasalProgramResult.ABNORMAL_PROGRAM, m.result)
    }

    @Test fun `basal dispatch - CancelTempBasalProgram uses plain Result`() {
        val m = createBasalResultModel(CancelTempBasalProgramResponse(TS, BASAL, result = 0))
        assertIs<CancelTempBasalProgramResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
    }

    @Test fun `basal dispatch - StartBasalProgram`() {
        val m = createBasalResultModel(StartBasalProgramResponse(TS, BASAL))
        assertIs<StartBasalProgramResultModel>(m)
    }

    @Test fun `basal dispatch - ResumeBasalProgram passthrough`() {
        val m = createBasalResultModel(
            ResumeBasalProgramResponse(TS, BASAL, segmentNo = 3, infusionSpeed = 1.25, infusionPeriod = 30, insulinRemains = 88.0)
        )
        assertIs<BasalInfusionResumeResultModel>(m)
        assertEquals(3, m.segmentNo)
        assertEquals(1.25, m.infusionSpeed)
        assertEquals(30, m.infusionPeriod)
        assertEquals(88.0, m.insulinRemains)
    }

    @Test fun `basal dispatch returns null when command is not a basal protocol`() {
        assertNull(createBasalResultModel(SetBasalProgramResponse(TS, PATCH, result = 0)))
    }

    // endregion

    // region createBolusResultModel dispatch -------------------------------------------------------

    @Test fun `bolus dispatch - StartImmeBolus`() {
        val m = createBolusResultModel(StartImmeBolusResponse(TS, BOLUS, result = 0, actionId = 9, expectedTime = 120, remain = 44.0))
        assertIs<StartImmeBolusResultModel>(m)
        assertEquals(SetBolusProgramResult.SUCCESS, m.result)
        assertEquals(9, m.actionId)
        assertEquals(120, m.expectedTime)
        assertEquals(44.0, m.remains)
    }

    @Test fun `bolus dispatch - CancelImmeBolus uses plain Result`() {
        val m = createBolusResultModel(CancelImmeBolusResponse(TS, BOLUS, result = 1, remains = 10.0, infusedAmount = 2.0))
        assertIs<CancelImmeBolusResultModel>(m)
        assertEquals(Result.FAILED, m.result)
        assertEquals(10.0, m.remains)
        assertEquals(2.0, m.infusedAmount)
    }

    @Test fun `bolus dispatch - StartExtendBolus`() {
        val m = createBolusResultModel(StartExtendBolusResponse(TS, BOLUS, result = 20, expectedTime = 300))
        assertIs<StartExtendBolusResultModel>(m)
        assertEquals(SetBolusProgramResult.EXCEED_LIMIT, m.result)
        assertEquals(300, m.expectedTime)
    }

    @Test fun `bolus dispatch - CancelExtendBolus uses plain Result`() {
        val m = createBolusResultModel(CancelExtendBolusResponse(TS, BOLUS, result = 0, infusedAmount = 3.5))
        assertIs<CancelExtendBolusResultModel>(m)
        assertEquals(Result.SUCCESS, m.result)
        assertEquals(3.5, m.infusedAmount)
    }

    @Test fun `bolus dispatch - DelayExtendBolus passthrough`() {
        val m = createBolusResultModel(DelayExtendBolusResponse(TS, BOLUS, delayedAmount = 1.75, expectedTime = 90))
        assertIs<DelayExtendBolusReportResultModel>(m)
        assertEquals(1.75, m.delayedAmount)
        assertEquals(90, m.expectedTime)
    }

    @Test fun `bolus dispatch returns null when command is not a bolus protocol`() {
        assertNull(createBolusResultModel(StartImmeBolusResponse(TS, PATCH, result = 0, actionId = 0, expectedTime = 0, remain = 0.0)))
    }

    // endregion

    // region protocol classifiers ------------------------------------------------------------------

    @Test fun `isPatchProtocol true for patch opcodes`() {
        listOf(
            0x11, 0x71, 0x12, 0x72, 0x15, 0x75, 0x16, 0x76, 0x17, 0x77, 0x18, 0x78, 0x19, 0x79,
            0x1A, 0x7A, 0x1B, 0x7B, 0x1C, 0x7C, 0x26, 0x86, 0x27, 0x87, 0x2A, 0x31, 0x91, 0x33,
            0x93, 0x94, 0x35, 0x95, 0x36, 0x96, 0x37, 0x97, 0x38, 0x98, 0x39, 0x99, 0x3A, 0x9A,
            0x3D, 0x9D, 0x9E, 0x3B, 0x9B, 0x3F, 0x9F, 0x4D, 0xA1, 0xA2, 0xA3, 0x47, 0xA7, 0x4A,
            0xBA, 0x4B, 0x1D, 0x7D, 0x48, 0xA8, 0xBB
        ).forEach { assertTrue(isPatchProtocol(it)) }
    }

    @Test fun `isPatchProtocol false for non-patch opcodes and unknown`() {
        listOf(
            0x13, 0x73, 0x14, 0x74, 0x21, 0x81, 0x22, 0x82, 0x23, 0x83, 0x24, 0x84, 0x25, 0x85,
            0x88, 0x29, 0x89, 0x2B, 0x8B, 0x2C, 0x8C, 0x2D, 0x8D, 0x9C, 0xFF
        ).forEach { assertFalse(isPatchProtocol(it)) }
    }

    @Test fun `isBasalProtocol true for basal opcodes`() {
        listOf(0x13, 0x73, 0x14, 0x74, 0x21, 0x81, 0x22, 0x82, 0x23, 0x83, 0x88, 0x2B, 0x8B, 0x2D, 0x8D)
            .forEach { assertTrue(isBasalProtocol(it)) }
    }

    @Test fun `isBasalProtocol false for non-basal opcodes and unknown`() {
        listOf(0x11, 0x12, 0x24, 0x84, 0x25, 0x29, 0x2C, 0xFF)
            .forEach { assertFalse(isBasalProtocol(it)) }
    }

    @Test fun `isBolusProtocol true for bolus opcodes`() {
        listOf(0x24, 0x84, 0x25, 0x85, 0x29, 0x89, 0x2C, 0x8C)
            .forEach { assertTrue(isBolusProtocol(it)) }
    }

    @Test fun `isBolusProtocol false for non-bolus opcodes and unknown`() {
        listOf(0x11, 0x13, 0x21, 0x22, 0x88, 0x2B, 0x2D, 0xFF)
            .forEach { assertFalse(isBolusProtocol(it)) }
    }

    @Test fun `protocol families are mutually exclusive for the representative opcodes`() {
        // Patch opcode -> only patch.
        assertTrue(isPatchProtocol(PATCH))
        assertFalse(isBasalProtocol(PATCH))
        assertFalse(isBolusProtocol(PATCH))
        // Basal opcode -> only basal.
        assertFalse(isPatchProtocol(BASAL))
        assertTrue(isBasalProtocol(BASAL))
        assertFalse(isBolusProtocol(BASAL))
        // Bolus opcode -> only bolus.
        assertFalse(isPatchProtocol(BOLUS))
        assertFalse(isBasalProtocol(BOLUS))
        assertTrue(isBolusProtocol(BOLUS))
    }

    // endregion

    // region response data-class basics ------------------------------------------------------------

    @Test fun `response data classes expose interface fields and copy semantics`() {
        val r = StopPumpReportResponse(
            timestamp = TS, command = PATCH, result = 0, mode = 1, causeId = 2,
            infusedBolusAmount = 1.0, unInfusedExtendBolusAmount = 0.5, temperature = 20
        )
        assertEquals(TS, r.timestamp)
        assertEquals(PATCH, r.command)
        assertEquals(30, r.copy(temperature = 30).temperature)
        assertNotEquals(r, r.copy(temperature = 30))
        assertEquals(r, r.copy())
    }

    // endregion
}
