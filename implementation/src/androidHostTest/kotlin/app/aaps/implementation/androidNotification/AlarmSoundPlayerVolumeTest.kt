package app.aaps.implementation.androidNotification

import android.content.Context
import android.media.MediaPlayer
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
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
import java.util.concurrent.TimeUnit

/** The volume of an alarm, with "Gradually increase notification volume" on and off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmSoundPlayerVolumeTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences: Preferences = mock()
    private val players = mutableListOf<MediaPlayer>()

    private lateinit var sut: AlarmSoundPlayerImpl

    @Before
    fun setUp() {
        whenever(preferences.get(BooleanKey.AlertOverrideDoNotDisturb)).thenReturn(true)
        ShadowMediaPlayer.setCreateListener { player, _ -> players += player }
        ShadowMediaPlayer.setMediaInfoProvider { MediaInfo(10_000, 0) }
        sut = AlarmSoundPlayerImpl(context, mock<AAPSLogger>(), preferences, mock<ResourceHelper>())
    }

    private fun play(increaseVolume: Boolean) {
        whenever(preferences.get(BooleanKey.AlertIncreaseVolume)).thenReturn(increaseVolume)
        sut.play(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL)
        ShadowLooper.idleMainLooper()
    }

    /** The volume started at zero, and the user could not hear the alarm for about a minute (#5705). */
    @Test
    fun `with increasing volume the user hears the alarm immediately and it becomes loud`() {
        play(increaseVolume = true)

        val player = shadowOf(players.single())
        assertThat(player.leftVolume).isEqualTo(0.25f)
        assertThat(player.rightVolume).isEqualTo(0.25f)

        ShadowLooper.idleMainLooper(119, TimeUnit.SECONDS)
        assertThat(player.leftVolume).isEqualTo(1f)
        assertThat(player.rightVolume).isEqualTo(1f)
    }

    @Test
    fun `without increasing volume the alarm starts at full volume`() {
        play(increaseVolume = false)

        assertThat(shadowOf(players.single()).leftVolume).isEqualTo(1f)
    }
}
