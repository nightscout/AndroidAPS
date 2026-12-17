package app.aaps.wear.alarm

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.DoNotDisturbRule
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The phone's alarm on the watch: a pump error, an automation alarm, a BG alarm. The phone sends the title and
 * text of its alarm screen when the alarm rings, and a vibrating notification shows them here, so the watch tells
 * why the phone makes a sound and the alarm can be answered from the wrist, with the buttons its notification has on the
 * phone (decided 2026-12-17): Dismiss, the alarm goes away, a BG alarm on every paired phone; and Silence for some
 * minutes, the phone is quiet and then rings again, with a new notification here. A swipe is Silence without a length. The
 * phone rings until it is answered, and a watch vibrates once per notification, so the notification is posted again every
 * half minute for five minutes. An answer on any side takes it away: the phone reports every stop. The "time to eat"
 * alarm is not sent here, the watch rings that one by itself ([app.aaps.wear.eatreminder.EatReminderWatch]).
 *
 * The alarm is kept in preferences, so a repeat can post it again also when the process was gone in between.
 *
 * While the watch is in Do Not Disturb and the phone's "Override Do Not Disturb mode" is off, the notification
 * only vibrates, as the phone's alarm does then, see [DoNotDisturbRule]. It also only vibrates when the user chose
 * Vibrate for the alarm's kind on the phone ([EventData.AlarmRinging.vibrateOnly]).
 */
@SingleIn(AppScope::class)
@Inject
class PhoneAlarmWatch(
    private val context: Context,
    private val sp: SP,
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val aapsLogger: AAPSLogger
) {

    private val alarmManager get() = context.getSystemService(AlarmManager::class.java)
    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)

    /** An alarm rings on the phone. A newer one takes the place of the one shown, as on the phone. */
    fun show(alarm: EventData.AlarmRinging) {
        aapsLogger.debug(LTag.WEAR, "Phone alarm: ${alarm.title} - ${alarm.status}")
        sp.putString(R.string.key_phone_alarm, alarm.serialize())
        sp.putLong(R.string.key_phone_alarm_since, System.currentTimeMillis())
        post(alarm)
        scheduleRepeat()
    }

    /** A repeat: posted again so the watch vibrates again, as long as the phone has not reported a stop. */
    fun repeat() {
        val alarm = shown() ?: return
        post(alarm)
        scheduleRepeat()
    }

    /** The alarm shown now, also when the process was gone since it came. */
    private fun shown(): EventData.AlarmRinging? = EventData.deserialize(sp.getString(R.string.key_phone_alarm, "")) as? EventData.AlarmRinging

    /** Dismiss: the alarm goes away on the phone, a BG alarm on every paired phone. The answer names the alarm shown here. */
    fun dismiss() {
        val alarm = shown()
        rxBus.send(EventWearToMobile(EventData.DismissAlert(System.currentTimeMillis(), everywhere = true, source = alarm?.source, key = alarm?.key)))
        clear()
    }

    /** Silence: the phone is quiet and rings again after [minutes], here too. Null, as for a swipe: the phone knows the length. */
    fun silence(minutes: Int?) {
        val now = System.currentTimeMillis()
        val alarm = shown()
        rxBus.send(
            EventWearToMobile(
                if (minutes == null) EventData.DismissAlert(now, source = alarm?.source, key = alarm?.key)
                else EventData.MuteAlert(now, minutes, source = alarm?.source, key = alarm?.key)
            )
        )
        clear()
    }

    /** The alarm is over, answered on the phone or here. */
    fun clear() {
        alarmManager.cancel(repeatIntent())
        notificationManager.cancel(NOTIFICATION_ID)
        sp.remove(R.string.key_phone_alarm)
        sp.remove(R.string.key_phone_alarm_since)
    }

    private fun scheduleRepeat() {
        val next = System.currentTimeMillis() + REPEAT_MS
        if (next <= sp.getLong(R.string.key_phone_alarm_since, 0L) + REPEAT_FOR_MS)
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, repeatIntent())
    }

    /**
     * The answers of [alarm] as buttons, and a swipe silences. Posted again on every repeat, so the watch vibrates again: not
     * alert-once on purpose. Our own cancel does not fire the delete intent. With [EventData.AlarmRinging.vibrateOnly] the
     * user chose Vibrate for it on the phone, so it is on the channel that only vibrates.
     */
    private fun post(alarm: EventData.AlarmRinging) {
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.phone_alarm_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = VIBRATION
            }
        )
        notificationManager.createNotificationChannel(
            NotificationChannel(SILENT_CHANNEL_ID, context.getString(R.string.phone_alarm_channel_silent), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = VIBRATION
            }
        )
        val quiet = alarm.vibrateOnly || DoNotDisturbRule.staysQuiet(preferences.get(BooleanKey.AlertOverrideDoNotDisturb), notificationManager.currentInterruptionFilter)
        val builder = NotificationCompat.Builder(context, if (quiet) SILENT_CHANNEL_ID else CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_icon)
            .setContentTitle(alarm.title)
            .setContentText(alarm.status)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alarm.status))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDeleteIntent(silenceIntent(null))
        // An urgent card that is not an alert has no answers of its own, and a phone app older than 4.1 sends none
        val noAnswers = !alarm.dismiss && alarm.silenceMinutes.isEmpty()
        if (alarm.dismiss) builder.addAction(0, context.getString(R.string.phone_alarm_dismiss), actionIntent(PhoneAlarmReceiver.ACTION_DISMISS, DISMISS_REQUEST_CODE))
        if (noAnswers) builder.addAction(0, context.getString(R.string.phone_alarm_silence), silenceIntent(null))
        val lengths = if (noAnswers && alarm.canMute) listOf(UiInteraction.MUTE_MINUTES) else alarm.silenceMinutes
        lengths.forEach { builder.addAction(0, context.getString(R.string.phone_alarm_silence_for, it), silenceIntent(it)) }
        notificationManager.notify(NOTIFICATION_ID, builder.build())
    }

    private fun repeatIntent(): PendingIntent = actionIntent(PhoneAlarmReceiver.ACTION_REPEAT, REPEAT_REQUEST_CODE)

    /** One request code per length: the extra does not tell two pending intents apart. */
    private fun silenceIntent(minutes: Int?): PendingIntent = actionIntent(PhoneAlarmReceiver.ACTION_SILENCE, SILENCE_REQUEST_CODE + (minutes ?: 0), minutes)

    private fun actionIntent(action: String, requestCode: Int, minutes: Int? = null): PendingIntent =
        PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, PhoneAlarmReceiver::class.java).setAction(action).putExtra(PhoneAlarmReceiver.EXTRA_MINUTES, minutes ?: 0),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private companion object {

        const val CHANNEL_ID = "AndroidAPS-PhoneAlarm"
        const val SILENT_CHANNEL_ID = "AndroidAPS-PhoneAlarm-silent"
        const val NOTIFICATION_ID = 4730
        const val REPEAT_REQUEST_CODE = 4730
        const val DISMISS_REQUEST_CODE = 4731

        /** And up, by the minutes. They belong to [PhoneAlarmReceiver] alone, so other numbers in the app do not matter. */
        const val SILENCE_REQUEST_CODE = 4800

        /** The notification is posted again this often, for this long after the alarm rang, until it is answered. */
        const val REPEAT_MS = 30_000L
        const val REPEAT_FOR_MS = 5 * 60_000L
        val VIBRATION = longArrayOf(0, 500, 300, 500, 300, 500)
    }
}
