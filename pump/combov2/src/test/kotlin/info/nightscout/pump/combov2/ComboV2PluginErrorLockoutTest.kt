package info.nightscout.pump.combov2

import app.aaps.core.interfaces.alerts.AlertCard
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.RecordingAlerts
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.parser.AlertScreenContent
import info.nightscout.pump.combov2.alerts.ComboAlertKind
import info.nightscout.pump.combov2.alerts.ComboAlerts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import java.util.concurrent.atomic.AtomicInteger

/**
 * The lockout after the Combo reports an error (#5263, #4479): the alert that names the error must
 * stay, the "cannot connect" hint is posted once and goes away with the lockout, and every error
 * ends its lockout after the timeout, not only the first one.
 */
class ComboV2PluginErrorLockoutTest {

    private data class Post(val id: NotificationId, val level: NotificationLevel, val validityCheck: (() -> Boolean)?)

    private class RecordingNotificationManager : NotificationManager {

        val posts = mutableListOf<Post>()
        val dismissed = mutableListOf<NotificationId>()

        override val notifications: StateFlow<List<AapsNotification>> = MutableStateFlow(emptyList())

        override fun cleanUp() {}

        override fun post(
            id: NotificationId, text: String, level: NotificationLevel, validMinutes: Int, sound: AlarmSound?,
            actions: List<NotificationAction>, validityCheck: (() -> Boolean)?
        ): NotificationHandle = record(id, level, validityCheck)

        override fun post(
            id: NotificationId, text: String, level: NotificationLevel, date: Long, validTo: Long, sound: AlarmSound?,
            actions: List<NotificationAction>, validityCheck: (() -> Boolean)?, alarmTitle: String?, alertCard: AlertCard?,
            tellWatch: Boolean,
            breakThroughDnd: Boolean,
            ringtoneUri: String?,
            systemText: String?,
            vibrateOnly: Boolean
        ): NotificationHandle = record(id, level, validityCheck)

        override fun post(
            id: NotificationId, textRef: TextRef, level: NotificationLevel, validMinutes: Int, date: Long, validTo: Long,
            sound: AlarmSound?, actions: List<NotificationAction>, validityCheck: (() -> Boolean)?
        ): NotificationHandle = record(id, level, validityCheck)

        override fun dismiss(id: NotificationId) {
            dismissed += id
        }

        override fun dismiss(handle: NotificationHandle) {}

        override fun muteAllAlarms() {}
        override fun clearLeftovers() {}

        private fun record(id: NotificationId, level: NotificationLevel, validityCheck: (() -> Boolean)?): NotificationHandle {
            posts += Post(id, level, validityCheck)
            return NotificationHandle(posts.size)
        }
    }

    private val notificationManager = RecordingNotificationManager()
    private val alerts = RecordingAlerts()
    private lateinit var plugin: ComboV2Plugin

    private val occlusion = AlertScreenContent.Error(4, AlertScreenContent.AlertScreenState.ERROR_TEXT)

    /** The status reads the timer asked for. The first one sees the error again, as a pump that still shows it. */
    private val statusReads = AtomicInteger()
    private val commandQueue: CommandQueue = mock {
        on { readStatus(any()) } doSuspendableAnswer {
            if (statusReads.incrementAndGet() == 1) plugin.notifyAboutComboAlert(occlusion)
            mock()
        }
    }

    @BeforeEach
    fun setUp() {
        val rh: ResourceHelper = mock {
            on { gs(any<Int>()) } doReturn "text"
            on { gs(any<Int>(), anyVararg()) } doReturn "text"
            on { gs(any<TextRef>()) } doReturn "text"
            on { gs(any<TextRef>(), anyVararg()) } doReturn "text"
        }
        plugin = ComboV2Plugin(
            aapsLogger = mock(),
            rh = rh,
            preferences = mock(),
            commandQueue = commandQueue,
            context = mock(),
            rxBus = mock(),
            sp = mock(),
            pumpSync = mock(),
            dateUtil = mock(),
            notificationManager = notificationManager,
            config = mock(),
            pumpEnactResultProvider = { mock() },
            bolusProgressData = mock(),
            concentrationHelper = mock(),
            comboAlerts = ComboAlerts(alerts, mock(), mock(), mock())
        )
    }

    @Test
    fun anErrorRaisesTheNamedAlertAndOneLockoutHint() {
        plugin.notifyAboutComboAlert(occlusion)

        assertThat(alerts.activeKinds()).containsExactly(ComboAlertKind.OCCLUSION)
        assertThat(notificationManager.posts.map { it.id to it.level })
            .containsExactly(NotificationId.COMBO_PUMP_ERROR_LOCKOUT to NotificationLevel.NORMAL)
        assertThat(plugin.pumpErrorObserved).isTrue()
    }

    /** The queue tries to connect about once a second. Each refused try used to replace the error card. */
    @Test
    fun refusedConnectsPostNothing() {
        plugin.notifyAboutComboAlert(occlusion)
        notificationManager.posts.clear()

        repeat(10) { plugin.connect("test") }

        assertThat(notificationManager.posts).isEmpty()
        assertThat(alerts.raised).hasSize(1)
    }

    @Test
    fun lockoutHintGoesAwayWhenTheFlagIsCleared() {
        plugin.notifyAboutComboAlert(occlusion)
        val hint = notificationManager.posts.single { it.id == NotificationId.COMBO_PUMP_ERROR_LOCKOUT }
        assertThat(hint.validityCheck?.invoke()).isTrue()

        plugin.clearPumpErrorObservedFlag()

        assertThat(hint.validityCheck?.invoke()).isFalse()
        assertThat(notificationManager.dismissed).contains(NotificationId.COMBO_PUMP_ERROR_LOCKOUT)
    }

    @Test
    fun warningDoesNotLockThePump() {
        plugin.notifyAboutComboAlert(AlertScreenContent.Warning(1, AlertScreenContent.AlertScreenState.TO_SNOOZE))

        assertThat(alerts.activeKinds()).containsExactly(ComboAlertKind.LOW_RESERVOIR)
        assertThat(notificationManager.posts).isEmpty()
        assertThat(plugin.pumpErrorObserved).isFalse()
    }

    /** The timer of the first error stayed in its field, so a second error started no timer (#4479). */
    @Test
    fun everyErrorEndsItsLockoutAfterTheTimeout() {
        plugin.pumpErrorTimeoutMillis = 50

        plugin.notifyAboutComboAlert(occlusion)
        assertThat(waitUntil { statusReads.get() == 2 && !plugin.pumpErrorObserved }).isTrue()

        plugin.notifyAboutComboAlert(occlusion)
        assertThat(plugin.pumpErrorObserved).isTrue()
        assertThat(waitUntil { statusReads.get() == 3 && !plugin.pumpErrorObserved }).isTrue()
    }

    /**
     * The status read after the timeout waits for the pump and can see the error again. That error came while the
     * first timer still held its field, so it started no timer, and the pump stayed locked until Refresh.
     */
    @Test
    fun anErrorSeenByTheStatusReadAfterTheTimeoutEndsItsLockoutToo() {
        plugin.pumpErrorTimeoutMillis = 50

        plugin.notifyAboutComboAlert(occlusion)

        // The first read sees the error again (locked once more), the second timer ends that lockout and reads again
        assertThat(waitUntil { statusReads.get() == 2 }).isTrue()
        assertThat(waitUntil { !plugin.pumpErrorObserved }).isTrue()
    }

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        return condition()
    }
}
