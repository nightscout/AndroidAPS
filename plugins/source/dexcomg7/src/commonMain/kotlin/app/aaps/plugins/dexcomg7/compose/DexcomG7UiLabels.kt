package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy

/**
 * Localized labels for the status screen.
 * Driver [G7WarmupState.message] codes stay English for logcat; UI maps them here.
 */
object DexcomG7UiLabels {

    fun phaseLabelRef(phase: G7WarmupState.Phase): TextRef = when (phase) {
        G7WarmupState.Phase.IDLE -> DexcomG7Strings.dexcom_g7_phase_idle
        G7WarmupState.Phase.PAIRING -> DexcomG7Strings.dexcom_g7_phase_pairing
        G7WarmupState.Phase.CONNECTING -> DexcomG7Strings.dexcom_g7_phase_connecting
        G7WarmupState.Phase.RECONNECTING -> DexcomG7Strings.dexcom_g7_phase_reconnecting
        G7WarmupState.Phase.WARMING -> DexcomG7Strings.dexcom_g7_phase_warming
        G7WarmupState.Phase.READY -> DexcomG7Strings.dexcom_g7_phase_ready
        G7WarmupState.Phase.FAILED -> DexcomG7Strings.dexcom_g7_phase_failed
    }

    /** The driver's messages of a normal round: the link closes after a reading and opens for the next. */
    private val ROUTINE_MESSAGES = setOf("egv_loop_exit", "waiting_for_next_adv", "waiting_for_adv")

    /**
     * True for a driver message that is part of normal work and no problem. The status screen shows
     * no message for these: the generic "if the problem continues" line next to a working sensor
     * read as if something were wrong.
     */
    fun isRoutineMessage(raw: String?): Boolean =
        raw != null && (raw in ROUTINE_MESSAGES || raw.startsWith("connect_attempt_"))

    /** The sensor did not accept the phone, and the driver waits before it asks again. */
    fun isRefusalPause(raw: String?): Boolean = raw?.startsWith(G7AuthRefusalPolicy.MESSAGE_PAUSED) == true

    /** The sensor did not accept the phone, whether the driver waits or has given up. Another code can be the cure. */
    fun isRefused(raw: String?): Boolean = isRefusalPause(raw) || raw?.startsWith(G7AuthRefusalPolicy.MESSAGE_LOCKED) == true

    /**
     * Maps driver/log message codes to user-facing copy. Unknown technical codes are not shown raw.
     */
    fun userMessageRef(raw: String?): TextRef {
        if (raw.isNullOrBlank()) return DexcomG7Strings.dexcom_g7_status_message_none
        return when {
            raw == "pairing" || raw.startsWith("pairing_attempt_") ->
                DexcomG7Strings.dexcom_g7_msg_pairing
            raw == "auth_ok" ->
                DexcomG7Strings.dexcom_g7_msg_auth_ok
            raw == "tx_time_session" ->
                DexcomG7Strings.dexcom_g7_msg_tx_session
            raw == "egv_loop_exit" || raw == "disconnect" || raw == "shutdown" || raw == "cancelled" ->
                DexcomG7Strings.dexcom_g7_msg_session_down
            // Before the generic auth line: these three say what the user has to do.
            raw.startsWith(G7AuthRefusalPolicy.MESSAGE_LOCKED) ->
                DexcomG7Strings.dexcom_g7_error_refused_stopped.withArgs(G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW)
            raw.startsWith(G7AuthRefusalPolicy.MESSAGE_PAUSED) ->
                DexcomG7Strings.dexcom_g7_msg_refused_pause
            raw.startsWith(G7PairingCerts.MESSAGE_MISSING) ->
                DexcomG7Strings.dexcom_g7_error_certs_missing
            raw.startsWith("G7_AUTH") || raw.contains("bond", ignoreCase = true) ->
                DexcomG7Strings.dexcom_g7_error_auth_bond
            raw.startsWith("G7_GATT") || raw.startsWith("G7_EGV") ||
                raw.startsWith("G7_CONTROL") || raw.startsWith("G7_SESSION") ||
                raw.startsWith("G7_RECONNECT") || raw.startsWith("G7_BACKFILL") ||
                raw.startsWith("G7_TIME") || raw.startsWith("G7_PAIR") ->
                DexcomG7Strings.dexcom_g7_error_connection
            else -> DexcomG7Strings.dexcom_g7_status_message_generic
        }
    }
}
