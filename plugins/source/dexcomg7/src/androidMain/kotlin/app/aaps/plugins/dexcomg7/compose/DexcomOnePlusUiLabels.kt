package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Composable
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import app.aaps.plugins.dexcomoneplus.pairing.OnePlusPairingCerts
import app.aaps.plugins.dexcomoneplus.session.OnePlusAuthRefusalPolicy

/**
 * Localized labels for ONE+ Status / Warm-up screens.
 * Driver [OnePlusWarmupState.message] codes stay English for logcat; UI maps them here.
 *
 * The [TextRef] forms are for code outside Compose (the status state builder), the Composable
 * forms for the screens. Both give the same text.
 */
object DexcomOnePlusUiLabels {

    fun phaseLabelRef(phase: OnePlusWarmupState.Phase): TextRef = when (phase) {
        OnePlusWarmupState.Phase.IDLE -> DexcomG7Strings.dexcom_oneplus_phase_idle
        OnePlusWarmupState.Phase.PAIRING -> DexcomG7Strings.dexcom_oneplus_phase_pairing
        OnePlusWarmupState.Phase.CONNECTING -> DexcomG7Strings.dexcom_oneplus_phase_connecting
        OnePlusWarmupState.Phase.RECONNECTING -> DexcomG7Strings.dexcom_oneplus_phase_reconnecting
        OnePlusWarmupState.Phase.WARMING -> DexcomG7Strings.dexcom_oneplus_phase_warming
        OnePlusWarmupState.Phase.READY -> DexcomG7Strings.dexcom_oneplus_phase_ready
        OnePlusWarmupState.Phase.FAILED -> DexcomG7Strings.dexcom_oneplus_phase_failed
    }

    @Composable
    fun phaseLabel(phase: OnePlusWarmupState.Phase): String = stringResource(phaseLabelRef(phase))

    /** The driver's messages of a normal round: the link closes after a reading and opens for the next. */
    private val ROUTINE_MESSAGES = setOf("egv_loop_exit", "waiting_for_next_adv", "waiting_for_adv")

    /**
     * True for a driver message that is part of normal work and no problem. The status screen shows
     * no message for these: the generic "if the problem continues" line next to a working sensor
     * read as if something were wrong.
     */
    fun isRoutineMessage(raw: String?): Boolean =
        raw != null && (raw in ROUTINE_MESSAGES || raw.startsWith("connect_attempt_"))

    /**
     * Maps driver/log message codes to user-facing copy. Unknown technical codes are not shown raw.
     */
    fun userMessageRef(raw: String?): TextRef {
        if (raw.isNullOrBlank()) return DexcomG7Strings.dexcom_oneplus_status_message_none
        return when {
            raw == "pairing" || raw.startsWith("pairing_attempt_") ->
                DexcomG7Strings.dexcom_oneplus_msg_pairing
            raw == "auth_ok" ->
                DexcomG7Strings.dexcom_oneplus_msg_auth_ok
            raw == "tx_time_session" ->
                DexcomG7Strings.dexcom_oneplus_msg_tx_session
            raw == "egv_loop_exit" || raw == "disconnect" || raw == "shutdown" || raw == "cancelled" ->
                DexcomG7Strings.dexcom_oneplus_msg_session_down
            // Before the generic auth line: these three say what the user has to do.
            raw.startsWith(OnePlusAuthRefusalPolicy.MESSAGE_LOCKED) ->
                DexcomG7Strings.dexcom_oneplus_error_refused_stopped.withArgs(OnePlusAuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW)
            raw.startsWith(OnePlusAuthRefusalPolicy.MESSAGE_PAUSED) ->
                DexcomG7Strings.dexcom_oneplus_msg_refused_pause
            raw.startsWith(OnePlusPairingCerts.MESSAGE_MISSING) ->
                DexcomG7Strings.dexcom_oneplus_error_certs_missing
            raw.startsWith("ONEPLUS_AUTH") || raw.contains("bond", ignoreCase = true) ->
                DexcomG7Strings.dexcom_oneplus_error_auth_bond
            raw.startsWith("ONEPLUS_GATT") || raw.startsWith("ONEPLUS_EGV") ||
                raw.startsWith("ONEPLUS_CONTROL") || raw.startsWith("ONEPLUS_SESSION") ||
                raw.startsWith("ONEPLUS_RECONNECT") || raw.startsWith("ONEPLUS_BACKFILL") ||
                raw.startsWith("ONEPLUS_TIME") || raw.startsWith("ONEPLUS_PAIR") ->
                DexcomG7Strings.dexcom_oneplus_error_connection
            else -> DexcomG7Strings.dexcom_oneplus_status_message_generic
        }
    }

    @Composable
    fun userMessage(raw: String?): String = stringResource(userMessageRef(raw))
}
