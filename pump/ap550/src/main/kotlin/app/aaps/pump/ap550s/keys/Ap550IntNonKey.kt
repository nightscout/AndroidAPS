package app.aaps.pump.ap550s.keys

import app.aaps.core.keys.interfaces.IntNonPreferenceKey

/**
 * Int values the AP550 driver stores but does not show on its own preference screen.
 */
enum class Ap550IntNonKey(
    override val key: String,
    override val defaultValue: Int
) : IntNonPreferenceKey {

    /** Index of the last configuration-change record the pump sent and we acknowledged. */
    PumpConfigChangeRecordIndex("ap550_pump_config_change_record_index", 0),

    /** Index of the last reset/vent record the pump sent and we acknowledged. */
    PumpResetAndVentRecordIndex("ap550_pump_reset_and_vent_record_index", 0),

    /** DCN version of the pump firmware (defaults to 0 = unset). */
    DcnVersion("ap550_dcn_version", 0),
}
