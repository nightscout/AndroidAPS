package app.aaps.implementation.androidNotification

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowMediaPlayer.MediaInfo
import org.robolectric.shadows.util.DataSource
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * What the player does with each request of the notification list (#5702). The list sends a request when another alarm
 * gets the sound. It also sends the same request again with each new text of an alarm that rings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmSoundPlayerImplTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences: Preferences = mock()
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** All media players of the alarm, the newest last. A new one means that the sound started from the beginning. */
    private val players = mutableListOf<MediaPlayer>()

    private lateinit var sut: AlarmSoundPlayerImpl

    @Before
    fun setUp() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(true)
        whenever(preferences.get(BooleanKey.AlertIncreaseVolume)).thenReturn(false)
        ShadowMediaPlayer.setCreateListener { player, _ -> players += player }
        ShadowMediaPlayer.setMediaInfoProvider { MediaInfo(10_000, 0) }
        shadowOf(notificationManager).setNotificationPolicyAccessGranted(true)
        // Robolectric starts with every volume at 0
        audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 5, 0)
        sut = AlarmSoundPlayerImpl(context, mock<AAPSLogger>(), preferences, mock<ResourceHelper>())
    }

    private fun play(sound: AlarmSound = AlarmSound.ALARM, ringtoneUri: String? = null) {
        sut.play(sound, AlarmSoundPlayer.OWNER_INTERNAL, breakThroughDnd = false, ringtoneUri = ringtoneUri)
        ShadowLooper.idleMainLooper()
    }

    private fun vibrate() {
        sut.vibrate(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL)
        ShadowLooper.idleMainLooper()
    }

    private fun stop() {
        sut.stop(AlarmSoundPlayer.OWNER_INTERNAL)
        ShadowLooper.idleMainLooper()
    }

    private fun doNotDisturb(on: Boolean) =
        notificationManager.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
        )

    private val vibrates: Boolean get() = shadowOf(vibrator).isVibrating
    private val plays: Boolean get() = players.lastOrNull()?.let { shadowOf(it).state == ShadowMediaPlayer.State.STARTED } == true

    @Test
    fun `the same alarm asked for again goes on and does not start from the beginning`() {
        play()

        play()

        assertThat(players).hasSize(1)
        assertThat(plays).isTrue()
    }

    /** Before #5702 the player saw the vibration as the sound of the newer alarm, and that alarm never made a sound. */
    @Test
    fun `an alarm with a sound plays it after one that only vibrated`() {
        vibrate()
        assertThat(vibrates).isTrue()

        play()

        assertThat(plays).isTrue()
        assertThat(vibrates).isFalse()
    }

    @Test
    fun `an alarm set to vibrate stops the sound of the one before`() {
        play()

        vibrate()

        assertThat(plays).isFalse()
        assertThat(vibrates).isTrue()
    }

    // ---- Do Not Disturb, with the override off ------------------------------------------------------

    @Test
    fun `in Do Not Disturb the alarm vibrates, also when it is asked for again`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        doNotDisturb(on = true)

        play()
        play()

        assertThat(vibrates).isTrue()
        assertThat(players).isEmpty()
    }

    /** The list sends the request again with the next reading. The player must check Do Not Disturb each time. */
    @Test
    fun `an alarm that vibrated in Do Not Disturb plays its sound once that is over`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        doNotDisturb(on = true)
        play()

        doNotDisturb(on = false)
        play()

        assertThat(plays).isTrue()
        assertThat(vibrates).isFalse()
    }

    @Test
    fun `an alarm that plays goes quiet when Do Not Disturb came on`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        play()

        doNotDisturb(on = true)
        play()

        assertThat(plays).isFalse()
        assertThat(vibrates).isTrue()
    }

    @Test
    fun `an alarm set to vibrate that takes over in Do Not Disturb still gives way to a sound later`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        doNotDisturb(on = true)
        play()
        vibrate()

        doNotDisturb(on = false)
        play()

        assertThat(plays).isTrue()
        assertThat(vibrates).isFalse()
    }

    // ---- the phone is muted, with the override off --------------------------------------------------

    /** The sound would play on a muted stream: nobody noticed the alarm after the one buzz of its card (S10e, 2026-12-17). */
    @Test
    fun `with the ringer on vibrate or silent the alarm vibrates, also when it is asked for again`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)

        for (mode in listOf(AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)) {
            audioManager.ringerMode = mode

            play()
            play()

            assertWithMessage("ringer mode $mode").that(vibrates).isTrue()
            assertWithMessage("ringer mode $mode").that(players).isEmpty()
            stop()
            assertWithMessage("stopped in ringer mode $mode").that(vibrates).isFalse()
        }
    }

    @Test
    fun `with the volume of notifications at zero the alarm vibrates`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)

        play()

        assertThat(vibrates).isTrue()
        assertThat(players).isEmpty()
    }

    /** The alarm stream is not muted by the ringer. */
    @Test
    fun `with the override on the ringer does not matter`() {
        audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)

        play()

        assertThat(plays).isTrue()
        assertThat(vibrates).isFalse()
    }

    @Test
    fun `an alarm plays its sound once the ringer is on again, and vibrates once it is off`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        play()

        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
        play()
        assertThat(plays).isTrue()
        assertThat(vibrates).isFalse()

        audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        play()
        assertThat(plays).isFalse()
        assertThat(vibrates).isTrue()
    }

    /** It is heard as soon as the user turns the volume up. */
    @Test
    fun `a muted phone that cannot vibrate plays the sound all the same`() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(false)
        shadowOf(vibrator).setHasVibrator(false)
        audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT

        play()

        assertThat(plays).isTrue()
    }

    // ---- the increasing volume, see also AlarmSoundPlayerVolumeTest ---------------------------------

    /** A new text of an alarm that rings must not take the volume back to the start (#5702). */
    @Test
    fun `the volume goes on rising when the same alarm is asked for again`() {
        whenever(preferences.get(BooleanKey.AlertIncreaseVolume)).thenReturn(true)
        play()
        ShadowLooper.idleMainLooper(60, TimeUnit.SECONDS)
        val reached = shadowOf(players.single()).leftVolume

        play()

        assertThat(shadowOf(players.single()).leftVolume).isEqualTo(reached)
        assertThat(reached).isGreaterThan(0.25f)
    }

    // ---- the user's ringtone ------------------------------------------------------------------------

    /** The bundled sound plays in its place. The same request must not stop it to try the ringtone again. */
    @Test
    fun `a ringtone that cannot be played does not start the alarm again each time`() {
        val broken = DataSource.toDataSource(context, Uri.parse(BROKEN_RINGTONE))
        ShadowMediaPlayer.addException(broken, IOException("gone"))
        play(ringtoneUri = BROKEN_RINGTONE)
        assertThat(plays).isTrue()
        assertThat(shadowOf(players.last()).dataSource).isNotEqualTo(broken)
        val started = players.size

        play(ringtoneUri = BROKEN_RINGTONE)

        assertThat(players).hasSize(started)
        assertThat(plays).isTrue()
    }

    private companion object {

        const val BROKEN_RINGTONE = "content://media/internal/audio/media/42"
    }
}
