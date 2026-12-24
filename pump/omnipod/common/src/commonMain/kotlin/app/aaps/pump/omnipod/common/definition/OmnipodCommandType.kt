package app.aaps.pump.omnipod.common.definition

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings


/**
 * Created by andy on 4.8.2019
 */
enum class OmnipodCommandType(val text: TextRef) {

    INITIALIZE_POD(OmnipodCommonStrings.omnipod_common_cmd_initialize_pod),  // First step of Pod activation
    INSERT_CANNULA(OmnipodCommonStrings.omnipod_common_cmd_insert_cannula),  // Second step of Pod activation
    DEACTIVATE_POD(OmnipodCommonStrings.omnipod_common_cmd_deactivate_pod),  //
    SET_BASAL_PROFILE(OmnipodCommonStrings.omnipod_common_cmd_set_basal_schedule),  //
    SET_BOLUS(OmnipodCommonStrings.omnipod_common_cmd_set_bolus),  //
    CANCEL_BOLUS(OmnipodCommonStrings.omnipod_common_cmd_cancel_bolus),  //
    SET_TEMPORARY_BASAL(OmnipodCommonStrings.omnipod_common_cmd_set_tbr),  //
    CANCEL_TEMPORARY_BASAL(OmnipodCommonStrings.omnipod_common_cmd_cancel_tbr_by_driver),  //
    DISCARD_POD(OmnipodCommonStrings.omnipod_common_cmd_discard_pod),  //
    GET_POD_STATUS(OmnipodCommonStrings.omnipod_common_cmd_get_pod_status),  //
    SET_TIME(OmnipodCommonStrings.omnipod_common_cmd_set_time),  //
    CONFIGURE_ALERTS(OmnipodCommonStrings.omnipod_common_cmd_configure_alerts),  //
    ACKNOWLEDGE_ALERTS(OmnipodCommonStrings.omnipod_common_cmd_silence_alerts),  //
    READ_POD_PULSE_LOG(OmnipodCommonStrings.omnipod_common_cmd_read_pulse_log),  //
    SUSPEND_DELIVERY(OmnipodCommonStrings.omnipod_common_cmd_suspend_delivery), RESUME_DELIVERY(OmnipodCommonStrings.omnipod_common_cmd_resume_delivery), PLAY_TEST_BEEP(OmnipodCommonStrings.omnipod_common_cmd_play_test_beep);

}