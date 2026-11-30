package app.aaps.implementation.androidNotification

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.net.Uri
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmAction
import app.aaps.core.interfaces.notifications.AlarmIntent
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.notifications.DoNotDisturbRule
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.rawRes
import app.aaps.implementation.R
import app.aaps.implementation.alerts.EatReminderReceiver
import app.aaps.implementation.androidNotification.AlarmNotificationManager.Companion.CHANNEL_SILENT
import app.aaps.implementation.androidNotification.AlarmNotificationManager.Companion.CHANNEL_SILENT_URGENT
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Builds and posts Android notifications for AAPS alarms. Replaces the old `AlarmSoundService` /
 * `AlarmSoundServiceHelper` foreground-service-based path.
 * Two alarm modalities:
 *  - [postFullScreenAlarm]: posts a notification on a sound-bearing channel and starts the looping
 *    [AlarmSoundPlayer], so the alarm is audible even when no activity can launch. It no longer uses a
 *    full-screen intent. When exact alarms are allowed it also wakes the screen and launches ErrorActivity
 *    through two `setAlarmClock` alarms (`scheduleScreenWakeAndLaunch`); without that permission only the
 *    screen stays dark. When the activity does launch it takes over the looping/ramped audio.
 *  - [postSilentAlarmNotification]: posts on a silent channel (heads-up and vibration). The sound comes
 *    from [AlarmSoundPlayer], which the caller starts.
 * Channels are created on the first post rather than at construction - see the `channels` field. Both
 * posting methods touch it before building anything, so a post can still never race their creation.
 */
@SingleIn(AppScope::class)
@Inject
class AlarmNotificationManager(
    private val context: Context,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val iconsProvider: IconsProvider,
    private val uiInteractionProvider: () -> UiInteraction,
    private val notificationHolderProvider: () -> NotificationHolder,
    private val alarmSoundPlayer: AlarmSoundPlayer,
    private val rh: ResourceHelper
) {

    companion object {

        const val GROUP_ID = "aaps_alarm_group"

        /**
         * Sound-suppressed channels used by [postSilentAlarmNotification], where audio is owned
         * externally by [app.aaps.core.interfaces.notifications.AlarmSoundPlayer]. Heads-up popup still
         * shows (IMPORTANCE_HIGH) and the channel vibrates, but it plays no sound. One for urgent alerts
         * and one for the others, because the vibration pattern belongs to the channel.
         * (Not used by [postFullScreenAlarm], which always posts on a sound-bearing channel so
         * the alarm is audible even when its full-screen activity can't launch.)
         */
        const val CHANNEL_SILENT_URGENT = "aaps_alarm_v2_silent_urgent"
        const val CHANNEL_SILENT = "aaps_alarm_v2_silent"

        /**
         * Since Android 8 a notification vibrates only as its channel says: `setVibrate` on the
         * notification is ignored. And an app cannot change the vibration of a channel that exists, only
         * the user can. The old channels had no vibration, so alarms did not vibrate at all, and the
         * channels that must vibrate got new ids (#5217). The old ones are deleted.
         */
        private val OLD_CHANNEL_IDS = listOf("aaps_alarm_fullscreen", "aaps_alarm_fullscreen_silent") +
            listOf("alarm", "boluserror", "error", "urgentalarm").flatMap { listOf("aaps_alarm_${it}_alarm", "aaps_alarm_${it}_notify") }

        /** Delay, vibrate, pause, vibrate... in ms */
        private val VIBRATION_URGENT = longArrayOf(1000, 1000, 1000, 1000)
        private val VIBRATION_NORMAL = longArrayOf(0, 100, 50, 100, 50)

        /** Stable id for runAlarm notification (single active full-screen alarm at a time). */
        const val NOTIFICATION_ID_FULL_SCREEN = 4712

        /** Request code for the screen-wake broadcast + its AlarmClockInfo show intent. */
        private const val WAKE_REQUEST_CODE = 4713

        /** Request code for the notification Mute action PendingIntent. */
        private const val MUTE_REQUEST_CODE = 4714

        /** Request code for the PendingIntent sent when the user swipes the notification away. */
        private const val SWIPE_REQUEST_CODE = 4715

        /** Request code for the extra action button of an alarm (see [AlarmAction]). */
        private const val ALARM_ACTION_REQUEST_CODE = 4716

        /**
         * Delay before the screen-wake / activity-launch alarms fire. Small buffer so both
         * setAlarmClock alarms register before firing; a ~1.5s wait to light the screen is
         * negligible for a medical alarm.
         */
        private const val SCREEN_WAKE_DELAY_MS = 1_500L

        /**
         * Base offset for per-AAPS-notification sound alarm IDs. The system notification ID is
         * `SOUND_ID_OFFSET + notificationKey`, where notificationKey is the `AapsNotification`'s
         * instanceKey (the `NotificationId.ordinal`, 0..~80, for single notifications; 10000+ for
         * `allowMultiple` ones). The 100_000 offset keeps both ranges well clear of
         * NotificationHolder=4711 and FULL_SCREEN=4712.
         */
        const val SOUND_ID_OFFSET = 100_000

        private val SOUND_NAMES: Map<AlarmSound, String> = mapOf(
            AlarmSound.ALARM to "alarm",
            AlarmSound.BOLUS_ERROR to "boluserror",
            AlarmSound.ERROR to "error",
            AlarmSound.URGENT_ALARM to "urgentalarm",
            AlarmSound.EAT_REMINDER to "eatreminder"
        )

        private val DISPLAY_NAMES: Map<AlarmSound, Int> = mapOf(
            AlarmSound.ALARM to R.string.alarm_channel_standard,
            AlarmSound.BOLUS_ERROR to R.string.alarm_channel_bolus_error,
            AlarmSound.ERROR to R.string.alarm_channel_error,
            AlarmSound.URGENT_ALARM to R.string.alarm_channel_urgent,
            AlarmSound.EAT_REMINDER to R.string.alarm_channel_eat_reminder
        )
    }

    private val mgr: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /**
     * Tracks active sound notification keys so [cancelAlarm] can clear all of them.
     * Per-AAPS-notification cancel goes through [cancelSoundAlarm] and only touches one id —
     * avoids the "dismissing notification A stops notification B's sound" bug that comes from
     * a shared singleton notification id.
     * IMPORTANT: every read/write of this field — AND the paired `mgr.notify`/`mgr.cancel`
     * call — must run inside `synchronized(activeSoundKeys)`. The post and cancel paths can be
     * called concurrently from unrelated threads (post comes from `NotificationManagerImpl`
     * under its own monitor; cancel comes from `UiInteractionImpl.stopAlarm` which has no
     * outer lock). Without pairing the notify/add (and remove/cancel) in one critical section
     * a global cancel can iterate-and-clear in between, leaving the just-posted system
     * notification orphaned.
     * Note on OS-driven dismissal: notifications are `setOngoing(true)` so the user can't
     * swipe to dismiss, but the OS may still trim notifications under memory pressure. In
     * that rare case `activeSoundKeys` will hold stale entries until the next `cancelAlarm()`
     * (which is harmless — `mgr.cancel(id)` for a no-longer-active id is a no-op).
     */
    private val activeSoundKeys: MutableSet<Int> = mutableSetOf()

    /**
     * The alarm screen intent of the background alarm the user has not answered yet, or null. Set by
     * [postFullScreenAlarm] and cleared by [cancelAlarm], where every way of answering the alarm ends.
     * Read through [unansweredAlarmIntent].
     * Guarded by [fullScreenLock], together with the paired `mgr.notify`/`mgr.cancel` of
     * [NOTIFICATION_ID_FULL_SCREEN], for the same reason as [activeSoundKeys].
     */
    private var unansweredAlarm: Intent? = null
    private val fullScreenLock = Any()

    /**
     * The channels, created once on first use rather than in an `init` block.
     * Android requires a channel to exist before anything posts to it, and **every** post goes through
     * [postFullScreenAlarm] or [postSilentAlarmNotification], both of which touch this first. So the
     * guarantee is the same as creating them in the constructor - and stronger in one way: it cannot be
     * missed by a code path that gets an instance some other way.
     * `lazy` is synchronized by default, so two threads posting at once still create them once.
     */
    private val channels: Unit by lazy { createChannels() }

    private fun createChannels() {
        mgr.createNotificationChannelGroup(NotificationChannelGroup(GROUP_ID, context.getString(R.string.alarm_channel_group)))

        // Harmless if absent.
        OLD_CHANNEL_IDS.forEach { mgr.deleteNotificationChannel(it) }

        // Silent channels for the ramp-enabled case. IMPORTANCE_HIGH keeps the heads-up
        // popup visible; vibration enabled because the user opted into ramp, not into a
        // completely-silent alert.
        for (urgent in listOf(true, false)) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    if (urgent) CHANNEL_SILENT_URGENT else CHANNEL_SILENT,
                    context.getString(if (urgent) R.string.alarm_channel_silent_urgent else R.string.alarm_channel_silent),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(null, null)
                    enableVibration(true)
                    vibrationPattern = if (urgent) VIBRATION_URGENT else VIBRATION_NORMAL
                    group = GROUP_ID
                    description = context.getString(R.string.alarm_channel_silent_description)
                }
            )
        }

        // Two sound-bearing channels per R.raw sound: one routed to STREAM_ALARM (overrides DND),
        // one routed to STREAM_NOTIFICATION (respects silent mode). Picked at post time based on
        // the user's AlertOverrideDoNotDisturb preference. The second one does not respect DND: the
        // notification is CATEGORY_ALARM, which DND lets ring when the profile allows alarms. So under
        // DND with the override off postFullScreenAlarm uses the silent channel instead.
        //
        // Both `runAlarm` (full-screen) and `startAlarm` (sound-only) use these channels. On the
        // full-screen path the channel's one-shot sound gives an audio cue at post time, before the
        // screen wake has brought up ErrorActivity - or when it cannot (no exact alarms, another app
        // on top). When ErrorActivity does come up, its looping ramped audio takes over — its volume
        // ramp starts at 0 so the overlap with the channel one-shot is inaudible.
        // These are only used by postFullScreenAlarm, so all of them vibrate with the urgent pattern.
        for ((sound, nameRes) in DISPLAY_NAMES) {
            val displayName = context.getString(nameRes)
            val uri: Uri = Uri.parse("android.resource://${context.packageName}/${sound.rawRes}")

            val alarmAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            mgr.createNotificationChannel(
                NotificationChannel(
                    channelIdForSound(sound, overrideDnd = true),
                    context.getString(R.string.alarm_channel_override_dnd, displayName),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(uri, alarmAttrs)
                    enableVibration(true)
                    vibrationPattern = VIBRATION_URGENT
                    group = GROUP_ID
                }
            )

            val notifyAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            // IMPORTANCE_HIGH gives heads-up popup behavior regardless of DND choice — silent mode
            // is enforced by USAGE_NOTIFICATION at the audio layer, not by channel importance.
            // For medical alarms we always want heads-up visibility.
            mgr.createNotificationChannel(
                NotificationChannel(
                    channelIdForSound(sound, overrideDnd = false),
                    context.getString(R.string.alarm_channel_respects_dnd, displayName),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(uri, notifyAttrs)
                    enableVibration(true)
                    vibrationPattern = VIBRATION_URGENT
                    group = GROUP_ID
                }
            )
        }
    }

    private fun channelIdForSound(sound: AlarmSound, overrideDnd: Boolean): String {
        // A Trio sound has no channel of its own (the looping player plays it). When the channel must
        // ring, the standard alarm channel is the closest one.
        val name = SOUND_NAMES[sound] ?: if (sound.isTrio) "alarm" else "error"
        val suffix = if (overrideDnd) "alarm" else "notify"
        return "aaps_alarm_v2_${name}_$suffix"
    }

    /**
     * Raise an alarm while AAPS is in the background: a sound-bearing notification, the looping
     * [AlarmSoundPlayer], and - when exact alarms are allowed - a screen wake that brings up
     * [UiInteraction.errorHelperActivity]. Without that permission the alarm still rings; only the screen
     * stays dark. While Do Not Disturb is on and the override is off it does not ring at all, it only
     * vibrates, see [DoNotDisturbRule].
     *
     * [eatReminder] marks the alarm of the "time to eat" timer: the notification then also has +5 min, and the
     * alarm screen offers +5 min instead of its 5 minute mute.
     */
    fun postFullScreenAlarm(status: String, title: String, sound: AlarmSound?, eatReminder: Boolean = false) {
        channels // created on first post, see the field
        // Reached only from the background / off-main branches of UiInteraction.runAlarm.
        //
        // Screen-wake + full-screen ErrorActivity launch no longer rely on USE_FULL_SCREEN_INTENT
        // (Google Play silently re-revokes it on every update for a sideloaded, non-alarm app, and it
        // only auto-launches on a locked screen anyway). Instead scheduleScreenWakeAndLaunch() below
        // fires two setAlarmClock alarms — one powers the display on (AlarmScreenWakeReceiver), one
        // launches ErrorActivity. Both need SCHEDULE_EXACT_ALARM; without it that step is skipped and
        // the notification and the sound below still ring.
        //
        // The sound-bearing notification posted here rings via the system channel one-shot (instant,
        // reliable) and is the lock-screen fallback UI when the activity can't be brought to the
        // foreground (another app on top — a background app cannot interrupt the foreground without FSI).
        // We ALSO start the looping/ramping AlarmSoundPlayer here (OWNER_FULLSCREEN) so the alarm keeps
        // sounding continuously even when ErrorActivity never foregrounds — reusing AAPS's existing
        // DummyService foreground state, exactly as the internal-notification alarm path does. The
        // EXTRA_POSTED_AT_ELAPSED_REALTIME stamp defers the loop past the channel one-shot to avoid
        // double-audio; if ErrorActivity does launch, it re-requests the same owner+sound, which the
        // player treats as idempotent (no restart glitch).
        val postedAt = SystemClock.elapsedRealtime()
        val intent = Intent(context, uiInteractionProvider().errorHelperActivity.java).apply {
            putExtra(AlarmIntent.EXTRA_SOUND, sound?.name)
            putExtra(AlarmIntent.EXTRA_STATUS, status)
            putExtra(AlarmIntent.EXTRA_TITLE, title)
            putExtra(AlarmIntent.EXTRA_POSTED_AT_ELAPSED_REALTIME, postedAt)
            putExtra(AlarmIntent.EXTRA_EAT_REMINDER, eatReminder)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_FULL_SCREEN,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val overrideDnd = preferences.get(BooleanKey.AlertOverrideDoNotDisturb)
        // A sound-bearing channel (matching the requested sound + DND preference) so the alarm is
        // audible from the notification regardless of whether the alarm activity ever launches.
        // Not while DND is on and the override is off: DND would let this CATEGORY_ALARM notification
        // ring, so the silent channel is used and only the vibration is left, see DoNotDisturbRule.
        val channelId =
            if (DoNotDisturbRule.staysQuiet(overrideDnd, mgr.currentInterruptionFilter)) CHANNEL_SILENT_URGENT
            else channelIdForSound(sound ?: AlarmSound.ERROR, overrideDnd)

        // Mute action so the user can silence the looping alarm straight from the lock-screen
        // notification when ErrorActivity isn't in the foreground (see AlarmMuteReceiver).
        val mutePendingIntent = PendingIntent.getBroadcast(
            context, MUTE_REQUEST_CODE,
            Intent(context, AlarmMuteReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Since Android 14 the user can swipe away even an ongoing notification (not on the lock
        // screen). A swipe works like Mute. Before, the looping sound went on with nothing left on
        // screen to stop it, and only a force stop of AAPS ended it (#5338).
        val swipePendingIntent = PendingIntent.getBroadcast(
            context, SWIPE_REQUEST_CODE,
            Intent(context, AlarmMuteReceiver::class.java).putExtra(AlarmMuteReceiver.EXTRA_SWIPED, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(iconsProvider.getNotificationIcon())
            .setContentTitle(title)
            .setContentText(status)
            .setStyle(NotificationCompat.BigTextStyle().bigText(status))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pendingIntent)
            .setDeleteIntent(swipePendingIntent)
            .addAction(0, rh.gs(app.aaps.core.ui.R.string.mute), mutePendingIntent)
            .apply {
                // +5 min next to Mute, so the timer can be moved from the lock screen. Mute ends the timer, like
                // every other way of stopping its alarm: UiInteraction.stopAlarm knows the eat alarm is the one shown.
                if (eatReminder) addAction(
                    0, rh.gs(CoreUiStrings.eat_reminder_extend, EatReminder.EXTEND_MINUTES),
                    PendingIntent.getBroadcast(
                        context, EatReminderReceiver.requestCodeOf(EatReminderReceiver.ACTION_EXTEND),
                        Intent(context, EatReminderReceiver::class.java).setAction(EatReminderReceiver.ACTION_EXTEND),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            }
            .build()

        // notify + set must be atomic relative to cancelAlarm - see unansweredAlarm.
        synchronized(fullScreenLock) {
            // Set even when the notification cannot be posted. The sound below still plays, and
            // opening AAPS is then the only way left to reach the alarm screen.
            unansweredAlarm = intent
            try {
                mgr.notify(NOTIFICATION_ID_FULL_SCREEN, notification)
                aapsLogger.debug(LTag.NOTIFICATION, "Posted full-screen alarm: $title - $status")
            } catch (ex: SecurityException) {
                // POST_NOTIFICATIONS revoked at runtime (Android 13+). The user's next return to
                // ComposeMainActivity refreshes the global PermissionsSheet (onResume → refresh),
                // which will surface the missing-permission state and offer to open Android settings.
                aapsLogger.error(
                    LTag.NOTIFICATION,
                    "Failed to post full-screen alarm \"$title\" — POST_NOTIFICATIONS likely revoked",
                    ex
                )
            }
        }

        // Continuous looping/ramping audio so the alarm keeps sounding even if ErrorActivity never
        // comes to the foreground (deferred past the channel one-shot via postedAt). Stopped by
        // muteAllAlarms() / ErrorActivity acknowledge, both of which stop OWNER_FULLSCREEN.
        sound?.let { alarmSoundPlayer.play(it, AlarmSoundPlayer.OWNER_FULLSCREEN, postedAt) }

        // Screen-wake + activity launch (independent of the notification above, so it still runs even if
        // POST_NOTIFICATIONS was revoked and mgr.notify threw).
        scheduleScreenWakeAndLaunch(pendingIntent)
    }

    /**
     * Wakes the display and launches [app.aaps.core.interfaces.ui.UiInteraction.errorHelperActivity]
     * for a background alarm without `USE_FULL_SCREEN_INTENT`, by firing two simultaneous
     * [AlarmManager.setAlarmClock] alarms (alarm-clock alarms are Doze-exempt and get the
     * background-activity-launch exemption):
     *  1. a broadcast to [AlarmScreenWakeReceiver], whose `ACQUIRE_CAUSES_WAKEUP` wake lock powers
     *     the screen on;
     *  2. [activityPendingIntent] (a `getActivity` at ErrorActivity), which the OS holds until the
     *     screen is on and then presents — over the keyguard when AAPS is the foreground task.
     * A small delay lets the alarms register before firing.
     *
     * `setAlarmClock` needs `SCHEDULE_EXACT_ALARM` from targetSdk 31 on, unless AAPS is excluded from
     * battery optimization; Android 14 and later deny the permission by default on a new install.
     * `canScheduleExactAlarms()` is true in either case. Without it this step is skipped rather than
     * letting a `SecurityException` reach whoever raised the alarm - the notification and the sound
     * already started, so the alarm still rings. `PluginPermissionsImpl` asks the user for it.
     *
     * Internal rather than private so a test can reach it: [postFullScreenAlarm] builds notification
     * channels, which a plain JVM test cannot construct.
     */
    internal fun scheduleScreenWakeAndLaunch(activityPendingIntent: PendingIntent) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!am.canScheduleExactAlarms()) {
            aapsLogger.warn(LTag.NOTIFICATION, "Exact alarms not allowed - alarm rings, but the screen is not woken")
            return
        }
        val triggerAt = System.currentTimeMillis() + SCREEN_WAKE_DELAY_MS
        val show = PendingIntent.getActivity(
            context, WAKE_REQUEST_CODE,
            Intent(context, uiInteractionProvider().mainActivity.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val wakeOp = PendingIntent.getBroadcast(
            context, WAKE_REQUEST_CODE,
            Intent(context, AlarmScreenWakeReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, show), wakeOp)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, show), activityPendingIntent)
        } catch (e: SecurityException) {
            // The permission was taken away between the check above and this call.
            aapsLogger.error(LTag.NOTIFICATION, "Exact alarms revoked - alarm rings, but the screen is not woken", e)
            return
        }
        aapsLogger.debug(LTag.NOTIFICATION, "Scheduled screen-wake + activity launch in ${SCREEN_WAKE_DELAY_MS}ms")
    }

    /**
     * Post a **silent** alarm notification on [CHANNEL_SILENT_URGENT] or [CHANNEL_SILENT]
     * (heads-up + vibration, no channel sound). The audio is owned by [AlarmSoundPlayer]; this
     * notification provides shade/lock-screen visibility and a tap target to open the app.
     * Tracked in [activeSoundKeys], so [cancelSoundAlarm] / [cancelAlarm] clear it.
     * @param notificationKey unique-per-AAPS-notification identifier (the `AapsNotification.instanceKey`)
     * @param urgent          true for URGENT-level alerts (stronger vibration)
     * @param deleteIntent    broadcast fired when the user swipes the notification away (Android 14+ allows swiping ongoing notifications), or null to ignore swipes
     */
    fun postSilentAlarmNotification(
        notificationKey: Int,
        title: String,
        body: String,
        urgent: Boolean,
        alarmAction: AlarmAction? = null,
        deleteIntent: PendingIntent? = null
    ) {
        channels // created on first post, see the field
        val builder = NotificationCompat.Builder(context, if (urgent) CHANNEL_SILENT_URGENT else CHANNEL_SILENT)
            .setSmallIcon(iconsProvider.getNotificationIcon())
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, iconsProvider.getIcon()))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(notificationHolderProvider().openAppIntent())
            .setDeleteIntent(deleteIntent)
        addAlarmAction(builder, alarmAction)

        val systemId = SOUND_ID_OFFSET + notificationKey
        try {
            // notify + add must be atomic relative to cancelAlarm/cancelSoundAlarm — see activeSoundKeys.
            synchronized(activeSoundKeys) {
                mgr.notify(systemId, builder.build())
                activeSoundKeys.add(notificationKey)
            }
            aapsLogger.debug(LTag.NOTIFICATION, "Posted silent alarm key=$notificationKey: $title - $body")
        } catch (ex: SecurityException) {
            // POST_NOTIFICATIONS revoked at runtime (Android 13+) — see postFullScreenAlarm.
            aapsLogger.error(
                LTag.NOTIFICATION,
                "Failed to post silent alarm \"$title\" key=$notificationKey — POST_NOTIFICATIONS likely revoked",
                ex
            )
        }
    }

    /**
     * Adds the extra action button of an alarm ("Hypo treated", "Acknowledge") to [builder], when the
     * alarm declares one.
     *
     * The button goes to a `BroadcastReceiver` and not to the in-app `NotificationAction` lambda,
     * because during the moment that matters, a real hypo at night, the phone is locked and the app
     * is not open.
     */
    private fun addAlarmAction(builder: NotificationCompat.Builder, action: AlarmAction?) {
        if (action == null) return
        val (label, receiver) = when (action) {
            AlarmAction.HYPO_TREATED    -> CoreUiStrings.alert_hypo_treated to HypoTreatedReceiver::class.java
            AlarmAction.CGM_ACKNOWLEDGE -> CoreUiStrings.cgm_alarm_acknowledge to CgmAlarmAcknowledgeReceiver::class.java
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context, ALARM_ACTION_REQUEST_CODE,
            Intent(context, receiver),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        builder.addAction(0, rh.gs(label), pendingIntent)
    }

    /**
     * Cancel a specific sound alarm by its [notificationKey] (the `AapsNotification.instanceKey`).
     * No-op if that key has no active notification. Use this when an individual AAPS notification is
     * dismissed/replaced/expired so we only cancel its own sound, not any concurrently active
     * alarms.
     */
    fun cancelSoundAlarm(notificationKey: Int) {
        val cancelled = synchronized(activeSoundKeys) {
            if (activeSoundKeys.remove(notificationKey)) {
                mgr.cancel(SOUND_ID_OFFSET + notificationKey)
                true
            } else false
        }
        if (cancelled) aapsLogger.debug(LTag.NOTIFICATION, "Cancelled sound alarm key=$notificationKey")
    }

    /**
     * An intent that opens the alarm screen for the background alarm the user has not answered yet,
     * or null when there is none.
     *
     * Android lets [postFullScreenAlarm] bring up that screen only in some cases, for example not
     * while another app is on top. Then the notification is the only way to reach the alarm, and
     * nothing in the main screen can stop it. `ComposeMainActivity` starts this intent when it comes
     * to the foreground, so opening AAPS also shows the alarm (#5338).
     */
    fun unansweredAlarmIntent(): Intent? = synchronized(fullScreenLock) { unansweredAlarm?.let { Intent(it) } }

    /**
     * Cancel all active AAPS alarm notifications (full-screen + every tracked sound alarm).
     * Used by the global stop paths: user-acknowledge from ErrorActivity, Mute on the notification
     * or a swipe of it (both through AlarmMuteReceiver), app onTerminate, Wear "mute all" gesture.
     */
    fun cancelAlarm() {
        synchronized(fullScreenLock) {
            mgr.cancel(NOTIFICATION_ID_FULL_SCREEN)
            unansweredAlarm = null
        }
        synchronized(activeSoundKeys) {
            activeSoundKeys.forEach { mgr.cancel(SOUND_ID_OFFSET + it) }
            activeSoundKeys.clear()
        }
        // Cancelling the notification does not silence the alarm. postFullScreenAlarm starts the
        // looping sound itself, as OWNER_FULLSCREEN, and that playback belongs to AlarmSoundPlayer
        // rather than to the notification - so it outlives the cancel unless it is stopped here.
        // This is the only path Mute on the notification, the Wear snooze and onTerminate all reach,
        // and none of them silenced the loop before (issue #5133).
        alarmSoundPlayer.stop(AlarmSoundPlayer.OWNER_FULLSCREEN)
        aapsLogger.debug(LTag.NOTIFICATION, "Cancelled all AAPS alarm notifications")
    }
}
