package app.aaps.wear.watchdirect

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.wear.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The low glucose alarm that the watch raises by itself with direct-to-watch, while the phone is away: a notification
 * with a Silence button, and a vibration that can wake the wearer at night. [WatchDirect] decides when. The alarms of
 * the phone come another way, see [app.aaps.wear.alarm.PhoneAlarmWatch].
 *
 * The vibration is marked as an alarm, which the silent mode of the watch does not block, and runs at full strength
 * where the watch lets us set it. The channel itself neither sounds nor vibrates, so the length is exactly the one
 * asked for.
 *
 * Silence (the button, or a swipe) stays on the watch: the phone does not know of this alarm. The alarm comes again
 * while the glucose stays low, see [WatchDirectReadings.shouldRaise].
 *
 * Adapted from `CgmAlarmWear` in nightscout/AndroidAPS pull request 5397 by t1dude (commit
 * `bec1b16ba20`), see the NOTICE file of this module.
 */
@SingleIn(AppScope::class)
@Inject
class WatchLowAlarm(
    private val context: Context,
    private val aapsLogger: AAPSLogger
) {

    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)
    private val vibrator: Vibrator? get() = context.getSystemService(Vibrator::class.java)

    /** Shows the alarm and vibrates. A low that got deeper takes the place of the one shown. */
    fun show(urgent: Boolean, title: String, message: String) {
        aapsLogger.debug(LTag.WEAR, "Low alarm of the watch: urgent=$urgent")
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.watch_direct_low_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
        val silence = silenceIntent()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_icon)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setDeleteIntent(silence)
            .addAction(R.drawable.ic_icon_snooze, context.getString(R.string.phone_alarm_silence), silence)
            .build()
        try {
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            aapsLogger.error(LTag.WEAR, "Low alarm notification not allowed", e)
        }
        vibrate(if (urgent) URGENT_VIBRATION_S else LOW_VIBRATION_S, urgent)
    }

    /** The wearer silenced it, or it is over. Our own cancel does not fire the delete intent. */
    fun remove() {
        notificationManager.cancel(NOTIFICATION_ID)
        vibrator?.cancel()
    }

    private fun silenceIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            context, NOTIFICATION_ID,
            Intent(context, WatchLowAlarmReceiver::class.java).setAction(WatchLowAlarmReceiver.ACTION_SILENCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun vibrate(seconds: Int, urgent: Boolean) {
        val vibrator = vibrator ?: return
        if (seconds <= 0 || !vibrator.hasVibrator()) return
        val timings = pattern(seconds, urgent)
        // Full strength. Without amplitudes the watch uses its default strength, and a low at night
        // has to wake the wearer.
        val effect =
            if (vibrator.hasAmplitudeControl()) VibrationEffect.createWaveform(timings, amplitudes(timings), -1)
            else VibrationEffect.createWaveform(timings, -1)
        try {
            // USAGE_ALARM: the silent mode of the watch does not block an alarm vibration. The watch app
            // runs from Android 11, and VibrationAttributes exists only from Android 13, so older
            // watches mark the alarm with AudioAttributes. Without this, the call failed there and the
            // alarm did not vibrate at all.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            else
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        } catch (e: Exception) {
            aapsLogger.error(LTag.WEAR, "Low alarm vibration failed", e)
        }
    }

    companion object {

        private const val CHANNEL_ID = "AndroidAPS-WatchLowAlarm"

        /** Clear of the ids the other watch notifications use. */
        private const val NOTIFICATION_ID = 7700

        /** About 10 s for an urgent low and 5 s for a low. */
        private const val URGENT_VIBRATION_S = 10
        private const val LOW_VIBRATION_S = 5

        /** The strongest amplitude [VibrationEffect.createWaveform] accepts (its range is 1..255). */
        const val MAX_AMPLITUDE = 255

        /**
         * On and off pulses (ms) that fill [seconds]: long pulses for urgent alarms, shorter ones
         * otherwise. Starts at once (the first value is the wait before the first pulse).
         */
        fun pattern(seconds: Int, urgent: Boolean): LongArray {
            val on = if (urgent) 900L else 600L
            val off = if (urgent) 300L else 400L
            val total = seconds * 1000L
            val timings = mutableListOf(0L)
            var used = 0L
            while (used < total) {
                val pulse = minOf(on, total - used)
                timings += pulse
                used += pulse
                if (used < total) {
                    timings += off
                    used += off
                }
            }
            return timings.toLongArray()
        }

        /** Full strength for each pulse in [timings] (odd positions), off for the gaps. */
        fun amplitudes(timings: LongArray): IntArray = IntArray(timings.size) { if (it % 2 == 1) MAX_AMPLITUDE else 0 }
    }
}
