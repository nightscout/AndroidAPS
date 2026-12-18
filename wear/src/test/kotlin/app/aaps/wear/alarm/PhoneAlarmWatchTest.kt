package app.aaps.wear.alarm

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** An answer on the watch is for the alarm that the watch shows, also when another one sounds on the phone by then. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhoneAlarmWatchTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val sp: SP = mock()
    private val preferences: Preferences = mock()
    private val rxBus: RxBus = mock()
    private var stored = ""
    private val sent = mutableListOf<EventData>()

    private lateinit var sut: PhoneAlarmWatch

    @Before
    fun setUp() {
        doAnswer { stored = it.arguments[1] as String; Unit }.whenever(sp).putString(eq(R.string.key_phone_alarm), any())
        doAnswer { stored }.whenever(sp).getString(eq(R.string.key_phone_alarm), any())
        doAnswer { stored = ""; Unit }.whenever(sp).remove(eq(R.string.key_phone_alarm))
        doAnswer { sent += (it.arguments[0] as EventWearToMobile).payload; Unit }.whenever(rxBus).send(any<Event>())
        sut = PhoneAlarmWatch(context, sp, preferences, rxBus, AAPSLoggerTest())
    }

    private fun shown() = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications

    private fun show() = sut.show(EventData.AlarmRinging(1L, "Low", "BG 3.6 mmol/l", canMute = true, dismiss = true, silenceMinutes = listOf(15), source = "bg", key = "glucose"))

    @Test
    fun `Dismiss names the alarm on the watch and takes it away`() {
        show()
        assertThat(shown()).hasSize(1)

        sut.dismiss()

        val answer = sent.single() as EventData.DismissAlert
        assertThat(answer.everywhere).isTrue()
        assertThat(answer.source to answer.key).isEqualTo("bg" to "glucose")
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `Silence names the alarm on the watch`() {
        show()

        sut.silence(15)

        val answer = sent.single() as EventData.MuteAlert
        assertThat(answer.minutes).isEqualTo(15)
        assertThat(answer.source to answer.key).isEqualTo("bg" to "glucose")
    }

    @Test
    fun `a swipe names the alarm on the watch and is for this phone only`() {
        show()

        sut.silence(null)

        val answer = sent.single() as EventData.DismissAlert
        assertThat(answer.everywhere).isFalse()
        assertThat(answer.source to answer.key).isEqualTo("bg" to "glucose")
    }
}
