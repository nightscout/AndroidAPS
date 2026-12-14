package app.aaps.plugins.dexcomg7

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.activities.DexcomG7StatusActivity
import app.aaps.plugins.dexcomg7.activities.DexcomG7WarmupActivity
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusState
import app.aaps.plugins.dexcomg7.compose.DexcomG7WarmupCountdown
import app.aaps.plugins.dexcomg7.compose.toCgmWarmupInfo
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import java.util.Date
import app.aaps.core.ui.R as CoreUiR

/** Importance of the shared ONE+ status channel. One value, so it can be changed in one place. */
internal const val DEXCOM_G7_STATUS_CHANNEL_IMPORTANCE = NotificationManager.IMPORTANCE_LOW

/**
 * Ongoing status-bar notification mirroring the live Dexcom ONE+ session / warm-up state
 * ([G7WarmupState]). It lets the user leave the warm-up screen and the app while the driver
 * session keeps running in the background: the notification reflects the honest phase
 * (connecting / reconnecting / warming) with a live countdown, and clears at READY / IDLE.
 *
 * Plugin-owned; touches no shared module.
 *
 * NOTE: [CoreUiR.drawable.notif_icon] is the shared status-bar glyph.
 *
 * @param bluetoothOn see [DexcomG7Host.bluetoothOn]
 */
class DexcomG7WarmupNotification(private val context: Context, private val bluetoothOn: () -> Boolean) {

    init {
        createChannel()
    }

    /** Reflect [state] into the ongoing notification, or clear it when there is nothing to show. */
    fun update(state: G7WarmupState) {
        when (state.phase) {
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.READY -> {
                cancel()
                return
            }

            else                      -> Unit
        }
        val now = System.currentTimeMillis()
        val reconnect = if (state.phase == G7WarmupState.Phase.RECONNECTING) {
            DexcomG7ReconnectNotice.of(state, now, bluetoothOff = !bluetoothOn())
        } else null
        // What the sensor itself says is wrong, when that is what this notification has to tell.
        val sensorProblem = sensorProblemText(state)
            ?.takeIf { DexcomG7ReconnectNotice.showsSensorProblem(state.phase, reconnect) }
        if (reconnect == DexcomG7ReconnectNotice.HIDE && sensorProblem == null) {
            cancel()
            return
        }

        val ongoing = state.phase != G7WarmupState.Phase.FAILED
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CoreUiR.drawable.notif_icon)
            .setContentTitle(context.getString(R.string.dexcom_g7_notif_title))
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            // A sensor with a problem is no warm-up: the tap opens the status screen.
            .setContentIntent(openDetailIntent(sensorProblem == null && DexcomG7ReconnectNotice.opensWarmupPage(state, now)))

        if (sensorProblem != null) {
            // No countdown and no busy bar: nothing is counted down, and the sensor is not being
            // searched for. It reports this state on its own, round after round.
            builder.setContentText(sensorProblem)
                .setStyle(NotificationCompat.BigTextStyle().bigText(sensorProblem))
                .setShowWhen(false)
        } else when (state.phase) {
            G7WarmupState.Phase.PAIRING      ->
                builder.setContentText(context.getString(R.string.dexcom_g7_notif_pairing))
                    .setProgress(0, 0, true)
                    .setShowWhen(false)

            G7WarmupState.Phase.CONNECTING   ->
                builder.setContentText(context.getString(R.string.dexcom_g7_notif_connecting))
                    .setProgress(0, 0, true)
                    .setShowWhen(false)

            G7WarmupState.Phase.RECONNECTING -> when (reconnect) {
                // Between two radio windows of a warm-up: the countdown, as while warming.
                DexcomG7ReconnectNotice.WARMUP_COUNTDOWN -> showWarmupCountdown(builder, state)

                // The phone's own Bluetooth is off. No busy bar: nothing is being tried.
                DexcomG7ReconnectNotice.BLUETOOTH_OFF    ->
                    builder.setContentText(context.getString(R.string.dexcom_g7_bluetooth_off))
                        .setStyle(
                            NotificationCompat.BigTextStyle()
                                .bigText(context.getString(R.string.dexcom_g7_bluetooth_off)),
                        )
                        .setShowWhen(false)

                // A reconnect that is really a long ADV silence must say so: the field case showed
                // an unchanging "Reconnecting…" for 18 min while nothing was happening.
                DexcomG7ReconnectNotice.STALE_MAC        ->
                    builder.setContentTitle(context.getString(R.string.dexcom_g7_notif_stale_mac_title))
                        .setContentText(context.getString(R.string.dexcom_g7_notif_stale_mac_text))
                        .setStyle(
                            NotificationCompat.BigTextStyle()
                                .bigText(context.getString(R.string.dexcom_g7_notif_stale_mac_text)),
                        )
                        .setProgress(0, 0, true).setShowWhen(false)

                DexcomG7ReconnectNotice.NO_SIGNAL        ->
                    builder.setContentText(
                        context.getString(R.string.dexcom_g7_notif_waiting_adv, (state.advSilenceMinutes ?: 0L).toInt()),
                    ).setProgress(0, 0, true).setShowWhen(false)

                else                                          ->
                    builder.setContentText(context.getString(R.string.dexcom_g7_notif_reconnecting))
                        .setProgress(0, 0, true).setShowWhen(false)
            }

            G7WarmupState.Phase.WARMING      -> showWarmupCountdown(builder, state)

            G7WarmupState.Phase.FAILED       ->
                builder.setContentTitle(context.getString(R.string.dexcom_g7_notif_failed_title))
                    .setContentText(context.getString(R.string.dexcom_g7_notif_failed_text))
                    .setShowWhen(false)

            else                             -> Unit
        }

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied on Android 13+ — nothing to show, session continues.
        }
    }

    /**
     * The text of the sensor state when it says something is wrong, or null. The same text as on
     * the status screen (`DexcomG7StatusState.sensorProblemRef`), resolved here from its name:
     * this class is built around a bare `Context` and has no text resolver.
     */
    private fun sensorProblemText(state: G7WarmupState): String? {
        val ref = DexcomG7StatusState.sensorProblemRef(state.message, state.sensorStateCode, state.phase)
            as? TextRef.Named ?: return null
        val id = DexcomG7StringIds.idOf(ref.name) ?: return null
        return context.getString(id, *ref.args.toTypedArray())
    }

    /** The warm-up title and text, with a live countdown when the end is known. */
    private fun showWarmupCountdown(builder: NotificationCompat.Builder, state: G7WarmupState) {
        builder.setContentTitle(context.getString(R.string.dexcom_g7_notif_warming_title))
            .setContentText(context.getString(R.string.dexcom_g7_notif_warming_text))
        val remaining = DexcomG7WarmupCountdown.resolveRemainingMs(
            state = state.toCgmWarmupInfo(),
            nowEpochMs = System.currentTimeMillis(),
            localFallbackEndsAtEpochMs = null,
        )
        if (remaining != null && remaining > 0L) {
            // Live status-bar countdown to end — no per-second updates needed.
            val endsAt = state.endsAtEpochMs ?: (System.currentTimeMillis() + remaining)
            builder.setWhen(endsAt)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        } else {
            builder.setProgress(0, 0, true).setShowWhen(false)
        }
    }

    /** One-shot alert. Not ongoing: the user must be able to dismiss it after reading the action. */
    fun alert(text: String) {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CoreUiR.drawable.notif_icon)
            .setContentTitle(context.getString(R.string.dexcom_g7_native))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOngoing(false)
        try {
            NotificationManagerCompat.from(context).notify(ALERT_ID, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied — the promotion result on the status screen still says it.
        }
    }

    fun cancel() {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }

    /** The start of the watch-only time the notice shows now. Null: no notice. */
    private var watchOnlySinceMs: Long? = null

    /** When the watch-only notice was last posted, for [DexcomG7Feed.remindAtScreenOn]. */
    private var watchOnlyShownAtMs: Long = 0L

    /** Shows the notice again when the phone screen turns on. Registered only while it shows. */
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) remindWatchOnly()
        }
    }
    private var screenOnRegistered = false

    /**
     * The loop runs only on the watch's readings since [sinceMs]: a silent ongoing notice. Null
     * takes it down. Posts only on a change, so a check every minute does not repeat it.
     *
     * No sound, on purpose: glucose still arrives, and these outages also happen at night. So the
     * notice shows again when the user turns the phone screen on, at most once every
     * [DexcomG7Feed.WATCH_ONLY_REMIND_MS], and the user sees it when they are awake. When the
     * watch stops too, the usual signal loss alarm comes, with its sound.
     */
    @Synchronized
    fun watchOnly(sinceMs: Long?) {
        if (sinceMs == null) {
            if (watchOnlySinceMs != null) {
                watchOnlySinceMs = null
                listenScreenOn(false)
                try {
                    NotificationManagerCompat.from(context).cancel(WATCH_ONLY_ID)
                } catch (_: Throwable) {
                }
            }
            return
        }
        if (sinceMs == watchOnlySinceMs) return
        watchOnlySinceMs = sinceMs
        postWatchOnly(sinceMs)
        listenScreenOn(true)
    }

    @Synchronized
    private fun remindWatchOnly() {
        val since = watchOnlySinceMs ?: return
        if (!DexcomG7Feed.remindAtScreenOn(watchOnlyShownAtMs, System.currentTimeMillis())) return
        // A notice that is already in the list does not move when posted again: take it down first.
        try {
            NotificationManagerCompat.from(context).cancel(WATCH_ONLY_ID)
        } catch (_: Throwable) {
        }
        postWatchOnly(since)
    }

    private fun postWatchOnly(sinceMs: Long) {
        watchOnlyShownAtMs = System.currentTimeMillis()
        val since = DateFormat.getTimeFormat(context).format(Date(sinceMs))
        val text = context.getString(R.string.dexcom_g7_notif_watch_only_text, since)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CoreUiR.drawable.notif_icon)
            .setContentTitle(context.getString(R.string.dexcom_g7_notif_watch_only_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openDetailIntent(warmupPage = false))
        try {
            NotificationManagerCompat.from(context).notify(WATCH_ONLY_ID, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied: the status screen still says it.
        }
    }

    private fun listenScreenOn(on: Boolean) {
        if (on == screenOnRegistered) return
        try {
            if (on) ContextCompat.registerReceiver(context, screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
            else context.unregisterReceiver(screenOnReceiver)
            screenOnRegistered = on
        } catch (_: IllegalArgumentException) {
            // Not registered: nothing to undo.
            screenOnRegistered = false
        }
    }

    /**
     * The silent notice of a stale Android bond (`G7BondRepair`). A tap opens the status screen,
     * where the Repair button is. No sound: the user may be asleep, and the repair needs them awake
     * and in front of the phone anyway, to accept the pairing request.
     */
    fun bondRepair(state: G7BondRepairState) {
        val text = when (state) {
            G7BondRepairState.NONE      -> {
                try {
                    NotificationManagerCompat.from(context).cancel(BOND_REPAIR_ID)
                } catch (_: Throwable) {
                }
                return
            }

            G7BondRepairState.BROKEN    -> context.getString(R.string.dexcom_g7_bond_broken_text)
            G7BondRepairState.REPAIRING -> context.getString(R.string.dexcom_g7_bond_repairing_text)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CoreUiR.drawable.notif_icon)
            .setContentTitle(context.getString(R.string.dexcom_g7_bond_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(openDetailIntent(warmupPage = false))
        try {
            NotificationManagerCompat.from(context).notify(BOND_REPAIR_ID, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied — the status screen still shows the state and its button.
        }
    }

    /**
     * Where a tap goes: the warm-up page while a warm-up runs or has failed, the status screen in
     * every other state. The warm-up page says nothing useful about a sensor that is long past its
     * warm-up, and its title would be wrong there.
     */
    private fun openDetailIntent(warmupPage: Boolean): PendingIntent {
        val target = if (warmupPage) DexcomG7WarmupActivity::class.java else DexcomG7StatusActivity::class.java
        val intent = Intent(context, target).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            // One request code per target, so the two do not replace each other's extras or flags.
            if (warmupPage) REQUEST_WARMUP else REQUEST_STATUS,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.dexcom_g7_notif_channel_name),
            DEXCOM_G7_STATUS_CHANNEL_IMPORTANCE,
        ).apply {
            description = context.getString(R.string.dexcom_g7_notif_channel_desc)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        // Android keeps the user's choices for a channel under its id: the name from before the driver was renamed to G7.
        private const val CHANNEL_ID = "DEXCOM_ONEPLUS_STATUS"
        private const val NOTIFICATION_ID = 8931

        /** Not 8931 (warm-up): the two would replace each other. */
        private const val ALERT_ID = 8933

        /** The watch-only notice, apart from the warm-up one: both can show at the same time. */
        private const val WATCH_ONLY_ID = 8934

        /** Its own id: it stays next to the warm-up notice and the alerts. */
        private const val BOND_REPAIR_ID = 8935

        private const val REQUEST_WARMUP = 0
        private const val REQUEST_STATUS = 1
    }
}

/**
 * What the ongoing notification shows for a [G7WarmupState.Phase.RECONNECTING] state.
 *
 * A ONE+ / G7 connects only for a few seconds about every 5 minutes. Between two readings the
 * driver waits for the next radio window and reports RECONNECTING. That is the normal state, so it
 * must not post a notification after every reading. Only a silence that is longer than one reading
 * interval, a sensor that seems to have changed, or a real error is shown. A lost signal also
 * raises its own alarm, see `DexcomG7SensorAlerts`.
 */
internal enum class DexcomG7ReconnectNotice {

    /** The normal wait between two readings: no notification. */
    HIDE,

    /** The wait between two radio windows of a warm-up: the warm-up countdown stays. */
    WARMUP_COUNTDOWN,

    /** No signal for [NO_SIGNAL_NOTICE_MINUTES] or more: at least one reading was missed. */
    NO_SIGNAL,

    /** The stored sensor address may be stale (sensor replaced or started elsewhere). */
    STALE_MAC,

    /** A reconnect after an error, or a refusal pause: shown as "Reconnecting". */
    RECONNECTING,

    /**
     * The phone's Bluetooth is off. The driver hears nothing then and cannot tell that from a silent
     * sensor, so it would say "no signal" and later "wrong sensor". This says what is really wrong.
     */
    BLUETOOTH_OFF;

    companion object {

        /** A reading comes about every 5 minutes. One more minute of margin before saying "no signal". */
        const val NO_SIGNAL_NOTICE_MINUTES = 6L

        /** Driver messages of the normal duty cycle, see `G7BleSession`. */
        private val NORMAL_CYCLE_MESSAGES = setOf("egv_loop_exit", "waiting_for_next_adv", "waiting_for_adv")
        private const val CONNECT_ATTEMPT_PREFIX = "connect_attempt_"

        /**
         * @param bluetoothOff the phone's Bluetooth is switched off. It takes the place of every
         *   notice about a silent or wrong sensor, but it does not show sooner than they would:
         *   the normal wait between two readings stays hidden.
         */
        fun of(state: G7WarmupState, nowMs: Long, bluetoothOff: Boolean = false): DexcomG7ReconnectNotice {
            val silenceMinutes = state.advSilenceMinutes ?: 0L
            val message = state.message
            val normalCycle = message == null || message in NORMAL_CYCLE_MESSAGES || message.startsWith(CONNECT_ATTEMPT_PREFIX)
            val problem = state.staleMacSuspected || silenceMinutes >= NO_SIGNAL_NOTICE_MINUTES || !normalCycle
            return when {
                bluetoothOff && problem                        -> BLUETOOTH_OFF
                state.staleMacSuspected                        -> STALE_MAC
                silenceMinutes >= NO_SIGNAL_NOTICE_MINUTES     -> NO_SIGNAL
                !normalCycle                                   -> RECONNECTING
                (state.endsAtEpochMs ?: 0L) > nowMs            -> WARMUP_COUNTDOWN
                else                                           -> HIDE
            }
        }

        /**
         * Whether a state of the sensor that says something is wrong takes the place of what the
         * phase would show.
         *
         * It does where the notification would otherwise be about a warm-up, a failure, or the
         * normal wait between two rounds (also when that wait is hidden: the problem holds between
         * two rounds, and a notification that comes and goes every five minutes helps nobody).
         * It does not where the phone has something more urgent to say about the link: Bluetooth
         * off, no signal for a long time, or a sensor that may be the wrong one.
         *
         * @param notice [of] for a `RECONNECTING` state, null in every other phase
         */
        fun showsSensorProblem(phase: G7WarmupState.Phase, notice: DexcomG7ReconnectNotice?): Boolean = when (phase) {
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.FAILED       -> true

            G7WarmupState.Phase.RECONNECTING ->
                notice == HIDE || notice == WARMUP_COUNTDOWN || notice == RECONNECTING

            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE         -> false
        }

        /**
         * True when a tap on the notification opens the warm-up page: a sensor that pairs or warms
         * up, a failed start (the page offers "try again"), or a warm-up whose end is still ahead.
         * Otherwise the tap opens the status screen.
         */
        fun opensWarmupPage(state: G7WarmupState, nowMs: Long): Boolean =
            state.phase == G7WarmupState.Phase.PAIRING ||
                state.phase == G7WarmupState.Phase.WARMING ||
                state.phase == G7WarmupState.Phase.FAILED ||
                (state.endsAtEpochMs ?: 0L) > nowMs
    }
}
