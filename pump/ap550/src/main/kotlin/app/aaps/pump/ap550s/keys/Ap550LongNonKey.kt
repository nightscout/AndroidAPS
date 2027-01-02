package app.aaps.pump.ap550s.keys

import app.aaps.core.keys.interfaces.LongNonPreferenceKey

/**
 * Long values the AP550 driver stores but does not show on its own preference screen.
 */
enum class Ap550LongNonKey(
    override val key: String,
    override val defaultValue: Long
) : LongNonPreferenceKey {

    /** Last time the pump TDD was fetched from the pump, as epoch millis. */
    LastPumpTddFetchAttemptTime("ap550_last_pump_tdd_fetch_attempt_time", 0L),

    /** Last time the driver asked the pump for its basal profile. */
    LastGetBasalTimestamp("ap550_last_get_basal_timestamp", 0L),

    /** Last time the BLE link connected. */
    LastConnection("ap550_last_connection", 0L),

    /** Last time the reset/fill history was uploaded from the pump. */
    MsgHistoryRefill("ap550_msg_history_refill", 0L),

    /** Start epoch millis of a temp basal that was running when the link dropped. */
    TempBasalRunningTimestamp("ap550_temp_basal_running_timestamp", 0L),

    /** Epoch millis of the disconnect moment, paired with [TempBasalRunningTimestamp]. */
    TempBasalRunningDisconnectTimestamp("ap550_temp_basal_running_disconnect_timestamp", 0L),

    /** Total duration of the disconnected temp basal, in ms. */
    TempBasalRunningDuration("ap550_temp_basal_running_duration", 0L),
}
