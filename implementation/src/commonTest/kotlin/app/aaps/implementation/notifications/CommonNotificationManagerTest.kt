package app.aaps.implementation.notifications

import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertCard
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.SystemNotificationPlatform
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.keys.interfaces.TextRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.reflect.KClass

/**
 * Covers the notification registry, which is the part that is the same on every platform.
 *
 * In `commonTest` rather than `androidHostTest` on purpose: this class was moved to `commonMain` so
 * that iOS could use it, and a test that only runs on the JVM would say nothing about that. Running
 * here means it runs on both the JVM and the iOS simulator. The cost is no Mockito, which is JVM
 * only - hence the hand written fakes below, which suit this test anyway because most of what
 * matters is the *order* of what reaches the platform.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CommonNotificationManagerTest {

    /** Records what the platform was asked to do, in order. */
    private class RecordingPlatform : SystemNotificationPlatform {

        val calls = mutableListOf<String>()
        var audibleKey: Int? = null
        var audibleSound: AlarmSound? = null
        var audibleCallCount = 0

        /** The last notification handed over, so tests can assert on fields Android decides with. */
        var lastShown: AapsNotification? = null

        override fun show(notification: AapsNotification, title: String) {
            lastShown = notification
            val urgent = notification.level == NotificationLevel.URGENT
            calls.add("show:${notification.instanceKey}:${notification.text}:urgent=$urgent")
        }

        override fun cancel(instanceKey: Int) {
            calls.add("cancel:$instanceKey")
        }

        override fun cancelAll() {
            calls.add("cancelAll")
        }

        var audibleVibrateOnly = false
        override fun setAudibleAlarm(instanceKey: Int?, sound: AlarmSound?, breakThroughDnd: Boolean, ringtoneUri: String?, vibrateOnly: Boolean) {
            audibleKey = instanceKey
            audibleSound = sound
            audibleVibrateOnly = vibrateOnly
            audibleCallCount++
            calls.add("audible:$instanceKey")
        }

        override fun onDismissed(callback: (Int) -> Unit) {}

        /** What [clearLeftovers] was told counts as this run's own. */
        var isCurrent: ((Int) -> Boolean)? = null
        override fun clearLeftovers(isCurrent: (Int) -> Boolean) {
            this.isCurrent = isCurrent
        }
    }

    /** Returns the literal for a [TextRef.Literal] and a fixed marker for anything else. */
    private object FakeTextResolver : TextResolver {

        override fun gs(ref: TextRef): String = (ref as? TextRef.Literal)?.text ?: "title"
        override fun gs(ref: TextRef, vararg args: Any?): String = gs(ref)
        override fun gsNotLocalised(ref: TextRef): String = gs(ref)
    }

    private object SilentLogger : AAPSLogger {

        override fun debug(message: String) {}
        override fun debug(enable: Boolean, tag: LTag, message: String) {}
        override fun debug(tag: LTag, message: String) {}
        override fun debug(tag: LTag, accessor: () -> String) {}
        override fun debug(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun warn(tag: LTag, message: String) {}
        override fun warn(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun info(tag: LTag, message: String) {}
        override fun info(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun error(tag: LTag, message: String) {}
        override fun error(tag: LTag, message: String, throwable: Throwable) {}
        override fun error(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun error(message: String) {}
        override fun error(message: String, throwable: Throwable) {}
        override fun error(format: String, vararg arguments: Any?) {}
        override fun debug(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun info(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun warn(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun error(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
    }

    /** Keeps what was sent. Nothing here listens, so the flow side is empty. */
    private class RecordingRxBus : RxBus {

        val sent = mutableListOf<Event>()

        override fun send(event: Event) {
            sent.add(event)
        }

        override fun <T : Event> toFlow(eventType: KClass<T>): Flow<T> = emptyFlow()
    }

    private val platform = RecordingPlatform()
    private val rxBus = RecordingRxBus()

    private fun createSut() =
        CommonNotificationManager(SilentLogger, FakeTextResolver, platform, rxBus, TestScope(UnconfinedTestDispatcher()))

    private fun toWear() = rxBus.sent.filterIsInstance<EventMobileToWear>().map { it.payload }

    private fun texts(sut: CommonNotificationManager) = sut.notifications.value.map { it.text }

    // ---------------------------------------------------------------------------------------------
    // The registry
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `a posted notification shows up in the list and on the platform`() = runTest {
        val sut = createSut()

        val handle = sut.post(NotificationId.TOAST_ALARM, "over the limit")

        assertEquals(listOf("over the limit"), texts(sut))
        assertContains(platform.calls, "show:${handle.instanceKey}:over the limit:urgent=true")
    }

    /**
     * A card this run has posted is its own and stays; any other key the platform finds is left from before. Asked
     * when the platform looks, so a card posted between the start of the clearing and the look also stays.
     */
    @Test
    fun `clearing the leftovers keeps the cards of this run`() = runTest {
        val sut = createSut()
        sut.clearLeftovers()
        val handle = sut.post(NotificationId.TOAST_ALARM, "over the limit")

        val isCurrent = platform.isCurrent!!
        assertEquals(true, isCurrent(handle.instanceKey))
        assertEquals(false, isCurrent(handle.instanceKey + 1))
    }

    /** allowMultiple = false, so a second post of the same id replaces the first rather than adding. */
    @Test
    fun `reposting the same id replaces instead of stacking`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "first")

        sut.post(NotificationId.TOAST_ALARM, "second")

        assertEquals(listOf("second"), texts(sut))
    }

    /** allowMultiple = true, so these are separate notifications with separate keys. */
    @Test
    fun `an id that allows multiple keeps both`() = runTest {
        val sut = createSut()

        val first = sut.post(NotificationId.AUTOMATION_MESSAGE, "one")
        val second = sut.post(NotificationId.AUTOMATION_MESSAGE, "two")

        assertNotEquals(first.instanceKey, second.instanceKey)
        assertEquals(listOf("one", "two"), texts(sut))
    }

    @Test
    fun `the list is ordered by level - most severe first`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.SCENE_CHAINED, "info", level = NotificationLevel.INFO)
        sut.post(NotificationId.TOAST_ALARM, "urgent", level = NotificationLevel.URGENT)

        assertEquals(listOf("urgent", "info"), texts(sut))
    }

    @Test
    fun `dismissing by handle removes only that instance`() = runTest {
        val sut = createSut()
        val first = sut.post(NotificationId.AUTOMATION_MESSAGE, "one")
        sut.post(NotificationId.AUTOMATION_MESSAGE, "two")

        sut.dismiss(first)

        assertEquals(listOf("two"), texts(sut))
        assertContains(platform.calls, "cancel:${first.instanceKey}")
    }

    @Test
    fun `dismissing by id removes every instance of it`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.AUTOMATION_MESSAGE, "one")
        sut.post(NotificationId.AUTOMATION_MESSAGE, "two")

        sut.dismiss(NotificationId.AUTOMATION_MESSAGE)

        assertTrue(sut.notifications.value.isEmpty())
    }

    /** Dismissing something that is not there must not touch the list or the platform. */
    @Test
    fun `dismissing an absent notification is a no-op`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "kept")
        platform.calls.clear()

        sut.dismiss(NotificationId.AUTOMATION_MESSAGE)

        assertEquals(listOf("kept"), texts(sut))
        assertTrue(platform.calls.isEmpty())
    }

    // ---------------------------------------------------------------------------------------------
    // Expiry
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `a notification past its validTo is gone by the next write`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.SCENE_CHAINED, "stale", date = 1_000L, validTo = 2_000L)

        // Any later write runs the expiry sweep.
        sut.post(NotificationId.TOAST_ALARM, "fresh")

        assertEquals(listOf("fresh"), texts(sut))
    }

    @Test
    fun `validTo of zero means it never expires`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.SCENE_CHAINED, "forever", date = 1_000L, validTo = 0L)

        sut.cleanUp()

        assertEquals(listOf("forever"), texts(sut))
    }

    @Test
    fun `a validityCheck that turns false drops the notification`() = runTest {
        var stillValid = true
        val sut = createSut()
        sut.post(NotificationId.SCENE_CHAINED, "conditional", validityCheck = { stillValid })
        assertEquals(1, sut.notifications.value.size)

        stillValid = false
        sut.cleanUp()

        assertTrue(sut.notifications.value.isEmpty())
    }

    // ---------------------------------------------------------------------------------------------
    // Alarm ownership - the part most worth pinning, because it is a handoff and not a flag.
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `an urgent notification with a sound takes the audio`() = runTest {
        val sut = createSut()

        val handle = sut.post(NotificationId.TOAST_ALARM, "alarm", sound = AlarmSound.ERROR)

        assertEquals(handle.instanceKey, platform.audibleKey)
        assertEquals(AlarmSound.ERROR, platform.audibleSound)
    }

    /** Sound is gated on URGENT: a sound on a lower level is deliberately ignored. */
    @Test
    fun `a sound below urgent never rings`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.SCENE_CHAINED, "quiet", level = NotificationLevel.INFO, sound = AlarmSound.ERROR)

        assertNull(platform.audibleKey)
    }

    /** The whole point of the owner slot: a second alarm must not restart the first one's sound. */
    @Test
    fun `a newer alarm takes over the audio`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "older", date = 1_000L, sound = AlarmSound.ERROR)

        val newer = sut.post(NotificationId.EOFLOW_PATCH_ALERT, "newer", date = 2_000L, sound = AlarmSound.ALARM)

        assertEquals(newer.instanceKey, platform.audibleKey)
        assertEquals(AlarmSound.ALARM, platform.audibleSound)
    }

    /** Dismissing the audible one promotes the next remaining alarm rather than going silent. */
    @Test
    fun `dismissing the sounding alarm promotes the next one`() = runTest {
        val sut = createSut()
        val older = sut.post(NotificationId.EOFLOW_PATCH_ALERT, "older", date = 1_000L, sound = AlarmSound.ERROR)
        val newer = sut.post(NotificationId.EOFLOW_PATCH_ALERT, "newer", date = 2_000L, sound = AlarmSound.ALARM)
        assertEquals(newer.instanceKey, platform.audibleKey)

        sut.dismiss(newer)

        assertEquals(older.instanceKey, platform.audibleKey)
        assertEquals(AlarmSound.ERROR, platform.audibleSound)
    }

    /**
     * Only urgent low breaks through Do Not Disturb. Before #5702 a newer alarm took the sound from it. With the
     * override off, the phone then only vibrated while BG was still urgently low.
     */
    @Test
    fun `an alarm that breaks through Do Not Disturb keeps the audio when a newer one comes`() = runTest {
        val sut = createSut()
        val urgentLow = sut.post(NotificationId.ALERT, "urgent low", date = 1_000L, sound = AlarmSound.ALARM, breakThroughDnd = true)

        val newer = sut.post(NotificationId.PLUGIN_WORK_FAILED, "newer", date = 2_000L, sound = AlarmSound.ERROR)
        assertEquals(urgentLow.instanceKey, platform.audibleKey)

        // The newer one is not lost: it has the audio as soon as the urgent low is answered
        sut.dismiss(urgentLow)
        assertEquals(newer.instanceKey, platform.audibleKey)
    }

    /** The phone must not stop a sound to vibrate for another alarm (#5702). */
    @Test
    fun `an alarm set to vibrate does not take the audio from one with a sound`() = runTest {
        val sut = createSut()
        val loud = sut.post(NotificationId.ALERT, "loud", date = 1_000L, sound = AlarmSound.ALARM)

        sut.post(NotificationId.ALERT, "vibrates", date = 2_000L, sound = AlarmSound.ALARM, vibrateOnly = true)

        assertEquals(loud.instanceKey, platform.audibleKey)
        assertEquals(false, platform.audibleVibrateOnly)
    }

    @Test
    fun `an alarm with a sound takes the audio from a newer one set to vibrate`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.ALERT, "vibrates", date = 2_000L, sound = AlarmSound.ALARM, vibrateOnly = true)

        val loud = sut.post(NotificationId.ALERT, "loud", date = 1_000L, sound = AlarmSound.ALARM)

        assertEquals(loud.instanceKey, platform.audibleKey)
        assertEquals(false, platform.audibleVibrateOnly)
    }

    /** Reposting while the same alarm still owns the audio must not re-trigger the sound. */
    @Test
    fun `the owner is not reset while it keeps owning`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "alarm", sound = AlarmSound.ERROR)
        val callsAfterFirst = platform.audibleCallCount

        sut.post(NotificationId.SCENE_CHAINED, "unrelated", level = NotificationLevel.INFO)

        assertEquals(callsAfterFirst, platform.audibleCallCount)
    }

    @Test
    fun `the last alarm going away silences the audio`() = runTest {
        val sut = createSut()
        val handle = sut.post(NotificationId.TOAST_ALARM, "alarm", sound = AlarmSound.ERROR)

        sut.dismiss(handle)

        assertNull(platform.audibleKey)
        assertNull(platform.audibleSound)
    }

    @Test
    fun `mute all clears audible alarms but leaves quiet notifications`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "loud", sound = AlarmSound.ERROR)
        sut.post(NotificationId.SCENE_CHAINED, "quiet", level = NotificationLevel.INFO)

        sut.muteAllAlarms()

        assertEquals(listOf("quiet"), texts(sut))
        assertNull(platform.audibleKey)
        assertContains(platform.calls, "cancelAll")
    }

    // ---------------------------------------------------------------------------------------------
    // The watch
    // ---------------------------------------------------------------------------------------------

    /** The watch shows what rings, so it tells why the phone makes a sound. These alarms have no mute on the phone. */
    @Test
    fun `the watch is told of the alarm that sounds`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.PUMP_ERROR, "Pump error", sound = AlarmSound.ALARM)

        val ringing = toWear().single() as EventData.AlarmRinging
        assertEquals("Pump error", ringing.status)
        assertEquals("title", ringing.title)
        assertEquals(false, ringing.canMute)
        assertEquals(false, ringing.dismiss)
        assertEquals(emptyList(), ringing.silenceMinutes)
    }

    /** The watch shows the buttons the alarm has on the phone. Its one "Mute 5 min" is for a watch app older than 4.1. */
    @Test
    fun `the watch is told of the answers of an alert`() = runTest {
        val sut = createSut()
        val card = AlertCard("bg", "glucose", AlertAnswers(dismiss = true, silenceMinutes = listOf(15)), onDismiss = {})

        sut.post(NotificationId.ALERT, "Low", level = NotificationLevel.URGENT, date = 1_000L, sound = AlarmSound.ALARM, alertCard = card)

        val ringing = toWear().single() as EventData.AlarmRinging
        assertTrue(ringing.dismiss)
        assertEquals(listOf(15), ringing.silenceMinutes)
        assertTrue(ringing.canMute)
        // For the answer: another alarm may sound on the phone by then
        assertEquals("bg" to "glucose", ringing.source to ringing.key)
    }

    /** The list opens by itself for an important card, but not for an alert: that one has its own place (2026-12-17). */
    @Test
    fun `only an important card that is no alert opens the list`() = runTest {
        val sut = createSut()
        val card = AlertCard("bg", "glucose", AlertAnswers(dismiss = true, silenceMinutes = listOf(15)), onDismiss = {})
        sut.post(NotificationId.ALERT, "Low", level = NotificationLevel.URGENT, date = 1_000L, sound = AlarmSound.ALARM, alertCard = card)
        sut.post(NotificationId.PUMP_ERROR, "Pump error", level = NotificationLevel.URGENT)
        sut.post(NotificationId.SCENE_CHAINED, "quiet", level = NotificationLevel.INFO)

        assertEquals(listOf("Pump error"), sut.notifications.value.filter { it.opensList }.map { it.text })
    }

    /** The user chose Vibrate: the phone's player and the watch both only vibrate. */
    @Test
    fun `an alarm set to vibrate tells the platform and the watch`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.ALERT, "Low", level = NotificationLevel.URGENT, date = 1_000L, sound = AlarmSound.ALARM, vibrateOnly = true)

        assertTrue(platform.audibleVibrateOnly)
        assertTrue((toWear().single() as EventData.AlarmRinging).vibrateOnly)
    }

    /** The watch follows the owner slot: the next alarm after a dismiss and silence at the end. */
    @Test
    fun `the watch is told of a hand-off and of silence`() = runTest {
        val sut = createSut()
        val older = sut.post(NotificationId.TOAST_ALARM, "older", date = 1_000L, sound = AlarmSound.ERROR)
        val newer = sut.post(NotificationId.EOFLOW_PATCH_ALERT, "newer", date = 2_000L, sound = AlarmSound.ALARM)

        sut.dismiss(newer)
        sut.dismiss(older)

        assertEquals(listOf("older", "newer", "older"), toWear().filterIsInstance<EventData.AlarmRinging>().map { it.status })
        assertTrue(toWear().last() is EventData.AlarmStopped)
    }

    @Test
    fun `mute all tells the watch that the sound stopped`() = runTest {
        val sut = createSut()
        sut.post(NotificationId.TOAST_ALARM, "loud", sound = AlarmSound.ERROR)

        sut.muteAllAlarms()

        assertTrue(toWear().last() is EventData.AlarmStopped)
    }

    @Test
    fun `a quiet notification is not sent to the watch`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.SCENE_CHAINED, "quiet", level = NotificationLevel.INFO)
        sut.dismiss(NotificationId.SCENE_CHAINED)

        assertTrue(toWear().isEmpty())
    }

    // ---------------------------------------------------------------------------------------------
    // Text
    // ---------------------------------------------------------------------------------------------

    /**
     * Pins what the platform is given, because Android decides with it.
     *
     * `NotificationManagerImpl` posts an urgent notification that carries a sound *silently*, since
     * the ramping audio is driven separately, and gates the plain visual one on a preference and on
     * there being no actions. An implementation can only do that if the registry hands over `sound`
     * and `actions`, so this asserts it does.
     */
    @Test
    fun `the platform is given the sound and the actions`() = runTest {
        val sut = createSut()
        val action = NotificationAction(TextRef.Literal("Snooze")) {}

        sut.post(NotificationId.TOAST_ALARM, "alarm", sound = AlarmSound.ERROR, actions = listOf(action))

        val shown = platform.lastShown
        assertEquals(AlarmSound.ERROR, shown?.sound)
        assertEquals(1, shown?.actions?.size)
        assertEquals(NotificationLevel.URGENT, shown?.level)
    }

    @Test
    fun `a TextRef is resolved when it is posted`() = runTest {
        val sut = createSut()

        sut.post(NotificationId.SCENE_CHAINED, TextRef.Literal("resolved text"))

        assertEquals(listOf("resolved text"), texts(sut))
    }
}
