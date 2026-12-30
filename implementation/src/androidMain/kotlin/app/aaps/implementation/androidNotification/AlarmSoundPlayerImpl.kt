package app.aaps.implementation.androidNotification

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.notifications.DoNotDisturbRule
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.rawRes
import app.aaps.implementation.notifications.AlarmVolumeRamp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Activity-less, foreground-service-less alarm audio player. Extracted from the old
 * `AlarmSoundService` / `ErrorActivity` MediaPlayer path so the full-screen alarm and the
 * internal-notification alarm share one implementation. See [AlarmSoundPlayer].
 *
 * Thread confinement: [play] and [stop] are thin shims that post their work to the **main looper**;
 * ALL access to [player] / [current] / [ramp] and every MediaPlayer call + callback
 * runs on that single thread. This makes the player race-free even though [play] may be invoked
 * from any thread (e.g. the thread a pump driver raises its alert on).
 *
 * Do Not Disturb: with the override off the sound is not started while Do Not Disturb is on, see
 * [DoNotDisturbRule]; the alarm vibrates until it is stopped instead. The same when the phone's ringer is on
 * vibrate or silent: the sound would play on a muted stream. With the override on the alarm stream is used,
 * which the ringer does not mute, and the Do Not Disturb profile decides.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class AlarmSoundPlayerImpl(
    private val context: Context,
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val rh: ResourceHelper
) : AlarmSoundPlayer {

    private val handler = Handler(Looper.getMainLooper())
    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)
    private val audioManager get() = context.getSystemService(AudioManager::class.java)

    /**
     * What the caller asked the player to do. The player compares it with the next request, to know if that is the same
     * alarm. So it keeps the ringtone that the caller asked for, also when the player cannot play that ringtone.
     */
    private data class Request(
        val sound: AlarmSound,
        val ownerTag: String,
        /** It plays in Do Not Disturb. Always true for urgent low. For all other alarms it is the user's override. */
        val overrideDnd: Boolean = false,
        /** The phone ringtone the user chose, or null: the bundled [sound]. */
        val ringtoneUri: String? = null,
        /** The user's Vibrate choice ([vibrate]): it makes no sound. */
        val vibrateOnly: Boolean = false
    )

    // --- main-looper-confined state ---
    private var player: MediaPlayer? = null

    /** The request of the alarm that is on now, or null when no alarm is on. */
    private var current: Request? = null

    /** The volume of the sound when "Gradually increase notification volume" is on. */
    private val ramp = AlarmVolumeRamp()

    /** True when the player cannot play the ringtone of [current]. The bundled sound plays then. */
    private var ringtoneFailed = false

    /** True while the phone vibrates: for the user's Vibrate choice, or in place of a sound ([staysQuiet]). */
    private var vibrating = false

    override fun play(sound: AlarmSound, ownerTag: String, breakThroughDnd: Boolean, ringtoneUri: String?) {
        handler.post { doPlay(sound, ownerTag, breakThroughDnd, ringtoneUri) }
    }

    override fun vibrate(sound: AlarmSound, ownerTag: String) {
        handler.post { doVibrate(sound, ownerTag) }
    }

    override fun stop(ownerTag: String) {
        handler.post { if (current?.ownerTag == ownerTag) doStop() }
    }

    /**
     * The alarm vibrates in a loop and makes no sound, until [stop]: the user's Vibrate choice. On the alarm usage, so
     * it comes through Do Not Disturb as far as the Do Not Disturb profile lets alarms through, as a sound would.
     */
    private fun doVibrate(sound: AlarmSound, ownerTag: String) {
        if (!vibrator(context).hasVibrator()) {
            // Not offered then, but a choice may come with settings from another phone: it rings rather than stay quiet
            aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: the phone cannot vibrate, the alarm plays its sound")
            doPlay(sound, ownerTag, breakThroughDnd = false, ringtoneUri = null)
            return
        }
        // The phone may vibrate already, also in place of a sound. It continues, but now for the Vibrate choice.
        val goesOn = vibrating && current?.ownerTag == ownerTag
        if (!goesOn) doStop()
        current = Request(sound, ownerTag, vibrateOnly = true)
        if (!goesOn) startVibrationLoop()
    }

    /** The vibration of an alarm, in a loop until [stop], on the alarm usage. Nothing on a phone that cannot vibrate. */
    private fun startVibrationLoop() {
        val vibrator = vibrator(context)
        if (!vibrator.hasVibrator()) return
        vibrator.vibrateFor(VibrationEffect.createWaveform(VIBRATION_LOOP, 0), alarm = true)
        vibrating = true
    }

    private fun doPlay(sound: AlarmSound, ownerTag: String, breakThroughDnd: Boolean, ringtoneUri: String?) {
        // Urgent low rings in Do Not Disturb also when the user's override is off. It uses the alarm stream for that.
        val request = Request(sound, ownerTag, overrideDnd = breakThroughDnd || preferences.get(BooleanKey.AlertOverrideDoNotDisturb), ringtoneUri = ringtoneUri)
        // The same request while its alarm is on does nothing. The notification list sends it again with each new text,
        // and that must not restart the volume ramp or the vibration.
        // Do Not Disturb and the ringer can change while the alarm is on. So the player also checks if the alarm must
        // vibrate or play now. An alarm set to Vibrate is a different request, so a sound that comes after it plays (#5702).
        val isOn = if (staysQuiet(request)) vibrating else player != null
        if (request == current && isOn) return

        doStop()
        current = request
        // Started at once. The start used to be deferred past the one-shot sound of the notification channel that
        // the deleted `postFullScreenAlarm` posted alongside it; the card that carries an alarm now is silent, so
        // there is nothing to wait out and no reason for the blocking MediaMetadataRetriever probe.
        startMediaPlayer()
    }

    /** True when [request] can only vibrate now: Do Not Disturb is on or the phone is muted, and the alarm does not override it. */
    private fun staysQuiet(request: Request): Boolean =
        DoNotDisturbRule.staysQuiet(request.overrideDnd, notificationManager.currentInterruptionFilter) || isMuted(request)

    /**
     * True when the sound of [request] would play but nobody would hear it. Without the override it plays as a notification,
     * and the ringer on vibrate or silent mutes those, as their volume at 0 does. On a phone that cannot vibrate it plays
     * all the same: it is heard as soon as the user turns the volume up.
     */
    private fun isMuted(request: Request): Boolean =
        !request.overrideDnd && vibrator(context).hasVibrator() &&
            (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL || audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION) == 0)

    private fun doStop() {
        if (vibrating) {
            vibrator(context).cancel()
            vibrating = false
        }
        handler.removeCallbacks(volumeRamp)
        player?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: IllegalStateException) {
                // already released / not started — ignore
            }
            mp.release()
        }
        player = null
        current = null
        ringtoneFailed = false
    }

    private fun startMediaPlayer() {
        val request = current ?: return
        val soundRes = request.sound.rawRes

        if (staysQuiet(request)) {
            // No sound then (decided 2026-10-30), but it vibrates until it is answered, as an alarm set to Vibrate. It
            // used to stay still after the one buzz of its card, 4 s, easily missed at night (Pixel, 2026-11-27; with the
            // ringer on vibrate S10e, 2026-12-17).
            val why = if (isMuted(request)) "The phone is muted" else "Do Not Disturb is on"
            aapsLogger.debug(LTag.CORE, "AlarmSoundPlayer: $why and the override is off, the alarm only vibrates")
            startVibrationLoop()
            return
        }
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(if (request.overrideDnd) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        try {
            val mp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                MediaPlayer(context.createAttributionContext("aapsAudio"))
            } else {
                MediaPlayer()
            }
            mp.setAudioAttributes(audioAttrs)
            // The user's ringtone, else the bundled sound. A ringtone that cannot be opened falls back at once: it
            // must never leave the alarm silent
            val ringtone = request.ringtoneUri?.takeUnless { ringtoneFailed }?.let { uri ->
                try {
                    mp.setDataSource(context, Uri.parse(uri))
                    true
                } catch (e: Exception) {
                    aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: ringtone $uri cannot be played, the bundled sound plays", e)
                    ringtoneFailed = true
                    mp.reset()
                    mp.setAudioAttributes(audioAttrs)
                    false
                }
            } == true
            if (!ringtone) {
                val afd = context.resources.openRawResourceFd(soundRes) ?: run {
                    aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: unable to open raw resource $soundRes")
                    mp.release()
                    return
                }
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            }
            mp.isLooping = true
            if (preferences.get(BooleanKey.AlertIncreaseVolume)) {
                val volume = ramp.start()
                mp.setVolume(volume, volume)
                handler.postDelayed(volumeRamp, AlarmVolumeRamp.FIRST_STEP_MS)
            } else {
                mp.setVolume(1f, 1f)
            }
            mp.setOnPreparedListener { prepared ->
                // doStop() may have nulled/replaced player before prepare completes (all on main) —
                // only start if we're still the active player, else release the stale one.
                if (player === prepared) prepared.start()
                else prepared.release()
            }
            mp.setOnErrorListener { failed, what, extra ->
                aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: MediaPlayer error what=$what extra=$extra")
                if (player === failed && request.ringtoneUri != null && !ringtoneFailed) {
                    // The ringtone failed while preparing or playing: the bundled sound plays instead, same owner
                    aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: ringtone failed, the bundled sound plays")
                    handler.removeCallbacks(volumeRamp)
                    player = null
                    failed.release()
                    ringtoneFailed = true
                    startMediaPlayer()
                } else doStop()
                true
            }
            // Assign before prepareAsync so doStop() can find it during the Preparing state.
            player = mp
            mp.prepareAsync()
        } catch (ex: Exception) {
            aapsLogger.error(LTag.CORE, "AlarmSoundPlayer: unhandled exception", ex)
        }
    }

    private val volumeRamp = object : Runnable {
        override fun run() {
            val volume = ramp.next()
            player?.setVolume(volume, volume)
            if (ramp.hasMore()) handler.postDelayed(this, ramp.delayMillis())
        }
    }

    private companion object {

        /** Off, on, off, on... in ms, repeated from the start: as long on as off, like a phone set to vibrate. */
        val VIBRATION_LOOP = longArrayOf(0, 1000, 1000)
    }
}

/** The phone's vibrator. A phone without one (a tablet) reports it with `hasVibrator()`. */
internal fun vibrator(context: Context): Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

/** On the usage of an alarm, which Do Not Disturb lets through, or else of a notification. */
internal fun Vibrator.vibrateFor(effect: VibrationEffect, alarm: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        vibrate(effect, VibrationAttributes.createForUsage(if (alarm) VibrationAttributes.USAGE_ALARM else VibrationAttributes.USAGE_NOTIFICATION))
    else vibrateBeforeAndroid13(effect, alarm)
}

// Android 12 cannot make VibrationAttributes: the usage comes with AudioAttributes, as the API asked then
@Suppress("DEPRECATION")
private fun Vibrator.vibrateBeforeAndroid13(effect: VibrationEffect, alarm: Boolean) =
    vibrate(effect, AudioAttributes.Builder().setUsage(if (alarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION).build())
