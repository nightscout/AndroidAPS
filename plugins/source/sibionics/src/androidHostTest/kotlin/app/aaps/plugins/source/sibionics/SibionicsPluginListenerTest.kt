package app.aaps.plugins.source.sibionics

import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsPluginListenerTest {

    private class FakeNotifications : NotificationManager {
        val posted = mutableListOf<Pair<NotificationId, String>>()
        val dismissed = mutableListOf<NotificationId>()
        val actionLists = mutableListOf<List<NotificationAction>>()
        override val notifications: StateFlow<List<AapsNotification>> =
            MutableStateFlow(emptyList())

        override fun cleanUp() = Unit

        override fun post(
            id: NotificationId,
            text: String,
            level: NotificationLevel,
            validMinutes: Int,
            sound: AlarmSound?,
            actions: List<NotificationAction>,
            validityCheck: (() -> Boolean)?,
        ): NotificationHandle {
            posted += id to text
            actionLists += actions
            return NotificationHandle(posted.size)
        }

        override fun post(
            id: NotificationId,
            text: String,
            level: NotificationLevel,
            date: Long,
            validTo: Long,
            sound: AlarmSound?,
            actions: List<NotificationAction>,
            validityCheck: (() -> Boolean)?,
            alarmTitle: String?,
            canMute: Boolean,
            tellWatch: Boolean,
            breakThroughDnd: Boolean,
            ringtoneUri: String?,
            systemText: String?,
            vibrateOnly: Boolean,
        ): NotificationHandle = post(id, text, level, 0, sound, actions, validityCheck)

        override fun post(
            id: NotificationId,
            textRef: TextRef,
            level: NotificationLevel,
            validMinutes: Int,
            date: Long,
            validTo: Long,
            sound: AlarmSound?,
            actions: List<NotificationAction>,
            validityCheck: (() -> Boolean)?,
        ): NotificationHandle = post(id, textRef.toString(), level, validMinutes, sound, actions, validityCheck)

        override fun dismiss(id: NotificationId) {
            dismissed += id
        }

        override fun dismiss(handle: NotificationHandle) = Unit

        override fun muteAllAlarms() = Unit

        override fun clearLeftovers() = Unit
    }

    private val notifications = FakeNotifications()
    private val delivered = mutableListOf<List<SibionicsBleManager.EmittedReading>>()
    private var now = 1_700_000_000_000L
    private var resetNow = 0
    private var postponedUntil = 0L

    private fun listener() = SibionicsPluginListener(
        notifications = notifications,
        signalLostText = "signal lost",
        sensorExpiredText = "expired",
        resetReminderText = { hours -> "reminder in $hours h" },
        resetNowAction = TextRef.Literal("Reset now"),
        postponeAction = TextRef.Literal("Postpone"),
        log = {},
        onValues = { readings, _ -> delivered += readings },
        onBatteryLevel = {},
        onResetNow = { resetNow++ },
        onPostponeReset = { postponedUntil = it },
        clock = { now },
    )

    @Test
    fun readingsDismissTheSignalLostNotification() {
        val l = listener()
        l.onDisconnected()
        assertFalse(l.sensorError)

        l.onReadings(listOf(SibionicsBleManager.EmittedReading(1_700_000_000L, 123.4f, 98.7f, 34f, 0f, 2, true)))

        assertEquals(listOf(NotificationId.SIBIONICS_SENSOR_ERROR, NotificationId.SIBIONICS_SIGNAL_LOST), notifications.dismissed)
        assertEquals(1, delivered.size)
        assertFalse(l.sensorError)
    }

    @Test
    fun aDisconnectBecomesAnErrorOnlyAfterSustainedSilence() {
        val l = listener()
        l.onReadings(listOf(SibionicsBleManager.EmittedReading(1_700_000_000L, 123.4f, 98.7f, 34f, 0f, 2, true)))
        l.onDisconnected()

        assertFalse(l.sensorError)
        assertFalse(l.hasSustainedSilence())

        now += 2L * SibionicsBleManager.STREAMING_TIMEOUT_MS + 1L

        assertTrue(l.hasSustainedSilence())
    }

    @Test
    fun disconnectPostsSignalLostWithTheConfiguredText() {
        listener().onDisconnected()
        assertEquals(listOf(NotificationId.SIBIONICS_SIGNAL_LOST to "signal lost"), notifications.posted)
    }

    @Test
    fun errorPostsSensorErrorWithTheMessage() {
        listener().onError("write rejected")
        assertEquals(listOf(NotificationId.SIBIONICS_SENSOR_ERROR to "write rejected"), notifications.posted)
    }

    @Test
    fun expiryIsPostedOnlyOnce() {
        val l = listener()
        l.onSensorExpired()
        l.onSensorExpired()

        assertEquals(listOf(NotificationId.SIBIONICS_SENSOR_EXPIRED to "expired"), notifications.posted)
    }

    @Test
    fun theReminderCountsHoursAndOffersResetAndPostpone() {
        val l = listener()
        l.onResetReminder(
            dueAtMs = now + 2 * 3_600_000L,
            hardDeadlineMs = now + 10 * 3_600_000L,
            nowMs = now,
        )

        assertEquals(listOf(NotificationId.SIBIONICS_RESET_REMINDER to "reminder in 2 h"), notifications.posted)
        val actions = notifications.actionLists.single()
        assertEquals(2, actions.size)

        actions[0].action()
        assertEquals(1, resetNow)
        assertTrue(notifications.dismissed.contains(NotificationId.SIBIONICS_RESET_REMINDER))

        actions[1].action()
        assertEquals(now + SibionicsResetPolicy.POSTPONE_MS, postponedUntil)
        assertEquals(2, notifications.dismissed.count { it == NotificationId.SIBIONICS_RESET_REMINDER })
    }
}
