package app.aaps.pump.ap550s.comm

import java.util.*
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
class MessageHashTableAP550 @Inject constructor(
    private val deps: Ap550MessageDeps
) : MessageHashTableBase {

    private var messages: HashMap<Int, MessageBase> = HashMap()

    init {
        put(MsgBolusStop(deps))                 // 0x0101 CMD_MEALINS_STOP
        put(MsgBolusStart(deps, 0.0, 0, ""))    // 0x0102 CMD_MEALINS_START_DATA
        put(MsgBolusStartWithSpeed(deps, 0.0, 0))       // 0x0104 CMD_MEALINS_START_DATA_SPEED
        put(MsgBolusPumpSendSyn(deps))            // 0x0106 CMD_BOLUS_PUMP_SEND_SYN

        put(MsgBolusProgress(deps))             // 0x0202 CMD_PUMP_THIS_REMAINDER_MEAL_INS
        put(MsgStatusProfile(deps))             // 0x0204 CMD_PUMP_CALCULATION_SETTING
        put(MsgStatusTempBasal(deps))           // 0x0205 CMD_PUMP_EXERCISE_MODE   泵上基础率返回值
        put(MsgStatusBolusExtended(deps))       // 0x0207 CMD_PUMP_EXPANS_INS_I
        put(MsgStatusBasic(deps))               // 0x020A CMD_PUMP_INITVIEW_I
        put(MsgStatus(deps))                    // 0x020B CMD_PUMP_STATUS

        put(MsgInitConnStatusTime(deps))        // 0x0301 CMD_PUMPINIT_TIME_INFO
        put(MsgInitConnStatusBolus(deps))       // 0x0302 CMD_PUMPINIT_BOLUS_INFO
        put(MsgInitConnStatusBasic(deps))       // 0x0303 CMD_PUMPINIT_INIT_INFO
        put(MsgInitConnStatusOption(deps))        // 0x0304 CMD_PUMPINIT_OPTION
        put(MsgCRCError(deps))                  // 0x0306 CMD_PUMPINIT_CRC_ERROR

        put(MsgSetTempBasalStart(deps, 0, 0))         // 0x0401 CMD_PUMPSET_EXERCISE_S
        put(MsgSetCarbsEntry(deps, 0, 0))                      // 0x0402 CMD_PUMPSET_HIS_S
        put(MsgSetTempBasalStop(deps))          // 0x0403 CMD_PUMPSET_EXERCISE_STOP
        put(MsgStatusTempBasalAbsolute(deps))   // 0x020d CMD_PUMP_TEMP_BASAL_ABS
        put(MsgSetTempBasalAbsoluteStart(deps, 0.0, 0))          // 0x020e CMD_PUMPSET_TEMP_ABS_START
        put(MsgSetExtendedBolusStop(deps))      // 0x0406 CMD_PUMPSET_EXPANS_INS_STOP
        put(MsgSetExtendedBolusStart(deps, 0.0, 0))     // 0x0407 CMD_PUMPSET_EXPANS_INS_S

        put(MsgPCCommStart(deps))               // 0x3001 CMD_CONNECT
        put(MsgPCCommStop(deps))                // 0x3002 CMD_DISCONNECT

        put(MsgHistoryBolus(deps))              // 0x3101 CMD_HISTORY_MEAL_INS
        put(MsgHistoryDailyInsulin(deps))       // 0x3102 CMD_HISTORY_DAY_INS
        put(MsgHistoryGlucose(deps))            // 0x3104 CMD_HISTORY_GLUCOSE
        put(MsgHistoryAlarm(deps))              // 0x3105 CMD_HISTORY_ALARM
        put(MsgRemainingInsulin(deps, 0))  // 0x3106 CMD_OBTAIN_REMAINING_INSULIN
        put(MsgHistoryCarbo(deps))              // 0x3107 CMD_HISTORY_CARBOHY
        put(MsgHistoryRefill(deps))             // 0x3108 CMD_HISTORY_REFILL
        put(MsgHistorySuspend(deps))            // 0x3109 CMD_HISTORY_SUSPEND
        put(MsgHistoryBasalHour(deps))          // 0x310A CMD_HISTORY_BASAL_HOUR
        put(MsgHistoryError(deps))              // 0x310C CMD_HISTORY_ERROR
        put(MsgHistoryDone(deps))               // 0x31F1 CMD_HISTORY_DONT_USED
        put(MsgHistoryParamModify(deps))        // 0x310E CMD_HISTORY_PARAM_MODIFY
        put(MsgHistoryBasalModify(deps))        // 0x310F CMD_HISTORY_BASAL_MODIFY

        put(MsgSettingBasal(deps))        // 0x3202 CMD_SETTING_V_BASAL_INS_I
        put(MsgSettingMeal(deps))        // 0x3203 CMD_SETTING_V_MEAL_SETTING_I
        put(MsgSettingProfileRatios(deps))      // 0x3204 CMD_SETTING_V_CCC_I
        put(MsgSettingMaxValues(deps))          // 0x3205 CMD_SETTING_V_MAX_VALUE_I
        put(MsgSettingBasalProfileAll(deps))    // 0x3206 CMD_SETTING_V_BASAL_PROFILE_ALL
        put(MsgSettingShippingInfo(deps))       // 0x3207 CMD_SETTING_V_SHIPPING_I
        put(MsgSettingGlucose(deps))            // 0x3209 CMD_SETTING_V_GLUCOSEandEASY
        put(MsgSettingPumpTime(deps))           // 0x320A CMD_SETTING_V_TIME_I
        put(MsgSettingUserOptions(deps))        // 0x320B CMD_SETTING_V_USER_OPTIONS
        put(MsgSettingActiveProfile(deps))      // 0x320C CMD_SETTING_V_PROFILE_NUMBER
        put(MsgSettingProfileRatiosAll(deps))   // 0x320D CMD_SETTING_V_CIR_CF_VALUE

        put(MsgSetSingleBasalProfile(deps, Array(24) { 0.0 }))                 // 0x3302 CMD_SETTING_BASAL_INS_S
        put(MsgGetBumpBasal(deps))                                                  // 0x3303 CMD_GET_BUMP_BASAL
        put(MsgSetBasalProfile(deps, 0.toByte(), Array(24) { 0.0 }))           // 0x3306 CMD_SETTING_BASAL_PROFILE_S
        put(MsgSetTime(deps, 0))                                              // 0x330A CMD_SETTING_TIME_S
        put(MsgSetUserOptions(deps))                                               // 0x330B CMD_SETTING_USER_OPTIONS_S
        put(MsgSetActivateBasalProfile(deps, 0.toByte()))                           // 0x330C CMD_SETTING_PROFILE_NUMBER_S

        put(MsgHistoryAll(deps))                // 0x41F2 CMD_HISTORY_ALL
        put(MsgHistoryNewDone(deps))            // 0x42F1 CMD_HISTORY_NEW_DONE
        put(MsgHistoryNew(deps))                // 0x42F2 CMD_HISTORY_NEW
        put(MsgCheckValue(deps))                // 0xF0F1 CMD_PUMP_CHECK_VALUE

        put(MsgBgReadingsDataFromTime(deps, 0, 0.0))   // 0xFF01  CMD_BG_READINGS_DATA_FROM_TIME
        put(MsgInitConnPairing(deps, 0))   // 0x1010  CMD_Init_Conn_Pairing
        put(MsgInitConnPairingCode(deps, 0))   // 0x1030  CMD_Init_Conn_Pairing_Code
        put(MsgConnectAuthTimeOut(deps))   // 0x1111  CMD_Connect_Auth_Time_Out

        put(MsgTempBasalHistory(deps, 0))   // 0x3301 CMD_TEMP_BASAL_HISTORY

        put(MsgDisconnectBle(deps))   // 0x0501 CMD_DISCONNECT_BLE

        put(MsgError(deps))                     // 0x0601 CMD_PUMPOWAY_SYSTEM_STATUS
        put(MsgErrorArray(deps))                // 0x0602 CMD_PUMPOWAY_SYSTEM_STATUS_ARRAY

        put(MsgGetLogIndex(deps))               // 0x0A01 CMD_GET_LOG_INDEX
        put(MsgBumpLog(deps, 0))        // 0x0A02 CMD_GET_BUMP_LOG
        put(MsgHostId(deps))               // 0x0A03 CMD_SEND_HOST_ID
        put(MsgStopInjection(deps, 0))               // 0x0A04 CMD_SEND_BUMP_STOP_RESUME

        put(MsgGetBolusTempbasalLog(deps, 1))          // 0x0A05 CMD_GET_BOLUS_TEMPBASAL_LOG
        put(MsgGetBolusTempbasalLogIndex(deps))               // 0x0A06 CMD_GET_BOLUS_TEMPBASAL_LOG_INDEX

        put(MsgResetVentRecordSync(deps, 0))          // 0x0A06 CMD_GET_RESET_VENT_RECORD_INDEX
        put(MsgResetVentRecordIndexSync(deps))               // 0x0A07 CMD_GET_RESET_VENT_REOCRD

        put(MsgCfgChangeIndexSync(deps))          // 0x0A08 CMD_GET_CFG_CHANGE_RECORD_INDEX
        put(MsgCfgChangeRecordSync(deps, 0))               // 0x0A09 CMD_GET_CFG_CHANGE_REOCRD
        put(MsgSetPumpMute(deps, 0))                // 0x0A0A CMD_SET_PUMP_MUTE
        put(MsgStatusPumpMute(deps))                // 0x0A0B CMD_STATUS_PUMP_MUTE

    }

    override fun put(message: MessageBase) {
        messages[message.command] = message
    }

    override fun findMessage(command: Int): MessageBase {
        return messages[command] ?: MessageBase(deps)
    }
}
