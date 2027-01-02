package app.aaps.implementation.alerts

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.GenericPump
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertPlatform
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.AlertSound
import app.aaps.core.interfaces.alerts.AlertStage
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.NightscoutAlert
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.alerts.SharedSilenceLink
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.SystemNotificationPlatform
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.notifications.CommonNotificationManager
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * The shared pump alerts against the real notification list, so the card, its level and its sound are what the
 * user would get. Never `advanceUntilIdle`: the list cleans up in a loop that re-arms itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlertsImplTest : TestBase() {

    /** What the notification list asks of the platform: which card owns the sound now. */
    private class RecordingSystemPlatform : SystemNotificationPlatform {

        var soundingKey: Int? = null
        override fun show(notification: AapsNotification, title: String) {}
        override fun cancel(instanceKey: Int) {}
        override fun cancelAll() {}
        var breaksThrough = false
        var vibrates = false

        /** How often the sound was stopped, because no card had one. */
        var silences = 0
        override fun setAudibleAlarm(instanceKey: Int?, sound: AlarmSound?, breakThroughDnd: Boolean, ringtoneUri: String?, vibrateOnly: Boolean) {
            if (instanceKey == null) silences++
            soundingKey = instanceKey
            breaksThrough = breakThroughDnd
            vibrates = vibrateOnly
        }

        override fun onDismissed(callback: (Int) -> Unit) {}
        override fun clearLeftovers(isCurrent: (Int) -> Boolean) {}
    }

    private class RecordingAlertPlatform : AlertPlatform {

        val screens = mutableListOf<String>()
        val chimes = mutableListOf<String>()
        val chimeSounds = mutableListOf<AlarmSound?>()
        val snoozes = mutableListOf<Pair<String, Long>>()
        val withdrawals = mutableListOf<String>()

        /** The screens and withdrawals in the order they came, for a test of the order. */
        val calls = mutableListOf<String>()
        val screenVibrations = mutableListOf<Boolean>()
        override fun showAlarmScreen(alert: Alert, vibrate: Boolean) {
            screens += alert.key
            screenVibrations += vibrate
            calls += "screen:${alert.key}"
        }

        /** What rings, as the core told last: what has a system notification on Android. */
        var ringing: List<Alert> = emptyList()
        val ringingKeys: List<String> get() = ringing.map { it.key }
        override fun ringing(alerts: List<Alert>) {
            ringing = alerts
        }

        val chimeRingtones = mutableListOf<String?>()
        val chimeVibrations = mutableListOf<Boolean>()
        val chimeBreaksThrough = mutableListOf<Boolean>()
        override fun chime(alert: Alert, sound: AlarmSound, ringtoneUri: String?, vibrateOnly: Boolean, breakThroughDnd: Boolean) {
            chimes += alert.key
            chimeSounds += sound
            chimeRingtones += ringtoneUri
            chimeVibrations += vibrateOnly
            chimeBreaksThrough += breakThroughDnd
        }

        val testsShown = mutableListOf<String>()
        override fun showTest(alert: Alert) {
            testsShown += alert.key
        }

        /** Android can; a test sets it off for a phone that cannot. */
        var vibrator = true
        override val canVibrate: Boolean get() = vibrator

        override fun snoozed(alert: Alert, until: Long) {
            snoozes += alert.key to until
        }

        override fun withdrawn(source: String, key: String) {
            withdrawals += key
            calls += "withdrawn:$key"
        }

        val bookings = mutableMapOf<String, Pair<Long, Boolean>>()
        var canBook = true

        override fun book(alert: Alert, at: Long, ring: Boolean): Boolean {
            if (canBook) bookings[alert.key] = at to ring
            return canBook
        }

        override fun unbook(source: String, key: String) {
            bookings.remove(key)
        }
    }

    private val scope = TestScope(StandardTestDispatcher())
    private val systemPlatform = RecordingSystemPlatform()
    private val alertPlatform = RecordingAlertPlatform()
    private val rh: TextResolver = mock()
    private val eventBus: RxBus = mock()
    private val dateUtil: DateUtil = mock()
    private val preferences: Preferences = mock()
    private val pumpSync: PumpSync = mock()
    private val persistenceLayer: PersistenceLayer = mock()
    private val config: Config = mock()
    private val activePlugin: ActivePlugin = mock()
    private val pump: PumpWithConcentration = mock()
    private val soundPlayer: AlarmSoundPlayer = mock()

    /** The client-control link as the test sets it, with what was sent through it. */
    private val link = object : SharedSilenceLink {
        var on = true
        val sent = mutableListOf<SharedSilence>()
        override fun available(): Boolean = on
        override fun send(silence: SharedSilence) {
            sent += silence
        }
    }
    private var storedShared = "[]"

    private var now = 1_000_000_000L
    private var storedSilences = "[]"
    private var storedChoices = "{}"
    private var storedBookings = "[]"
    private var storedPauses = "{}"
    private var storedSounds = "{}"

    private lateinit var notificationManager: CommonNotificationManager
    private lateinit var sut: AlertsImpl

    @BeforeEach
    fun setUp() {
        whenever(dateUtil.now()).thenAnswer { now }
        doAnswer { (it.arguments[0] as? TextRef.Literal)?.text ?: "text" }.whenever(rh).gs(any<TextRef>())
        whenever(rh.gs(any<TextRef>(), anyVararg())).thenReturn("text")
        whenever(preferences.get(StringNonKey.AlertSilences)).thenAnswer { storedSilences }
        doAnswer { storedSilences = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertSilences), any<String>())
        whenever(preferences.get(StringNonKey.AlertChoices)).thenAnswer { storedChoices }
        doAnswer { storedChoices = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertChoices), any<String>())
        whenever(preferences.get(StringNonKey.AlertBookings)).thenAnswer { storedBookings }
        doAnswer { storedBookings = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertBookings), any<String>())
        whenever(preferences.get(StringNonKey.AlertPauses)).thenAnswer { storedPauses }
        whenever(preferences.get(StringNonKey.AlertSounds)).thenAnswer { storedSounds }
        whenever(preferences.get(StringNonKey.AlertSharedSilences)).thenAnswer { storedShared }
        doAnswer { storedShared = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertSharedSilences), any<String>())
        doAnswer { storedSounds = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertSounds), any<String>())
        doAnswer { storedPauses = it.arguments[1] as String; Unit }.whenever(preferences).put(eq(StringNonKey.AlertPauses), any<String>())
        // A booking is raised only after the app start
        whenever(config.appInitialized).thenReturn(true)
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.model()).thenReturn(GenericPump)
        whenever(pump.serialNumber()).thenReturn("serial")
        // The phone that runs the loop; a client is the exception, set in its own test
        whenever(config.APS).thenReturn(true)
        // Its default on the phone that runs the loop
        whenever(preferences.get(BooleanKey.NsClientCreateAnnouncementsFromErrors)).thenReturn(true)
        // No record of an occurrence yet; a restart test gives its own
        runBlocking { whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(emptyList()) }
        notificationManager = CommonNotificationManager(aapsLogger, rh, systemPlatform, eventBus, scope)
        sut = newAlerts()
    }

    private val catalogue = object : AlertKindCatalogue {
        override val title: TextRef = TextRef.Literal("AAPS")
        override val kinds: List<AlertKind> = CoreAlert.entries
        override fun inUse(): Boolean = true
    }

    private fun newAlerts() =
        AlertsImpl(aapsLogger, notificationManager, alertPlatform, preferences, pumpSync, persistenceLayer, config, activePlugin, rh, eventBus, dateUtil, soundPlayer, { link }, scope, { setOf(catalogue) })

    /** A kind for the tests, named after the alert's key unless a test gives its own. */
    private data class TestKind(
        override val source: String,
        override val origin: AlertOrigin,
        val name: String,
        override val isProtected: Boolean = false,
        override val group: AlertGroup? = null
    ) : AlertKind {

        override val id: String get() = "$source.$name"
        override val title: TextRef get() = TextRef.Literal(name)
    }

    private fun alert(
        key: String = "occlusion",
        severity: AlertSeverity = AlertSeverity.CRITICAL,
        raisedAt: Long = 500L,
        source: String = "pump",
        origin: AlertOrigin = AlertOrigin.PUMP,
        action: AlertAction? = null,
        lifetime: AlertLifetime = AlertLifetime.CONDITION,
        kind: AlertKind = TestKind(source, origin, key),
        onAnswered: (() -> Unit)? = null
    ) = Alert(
        kind = kind, key = key, severity = severity, title = TextRef.Literal(key), raisedAt = raisedAt,
        action = action, lifetime = lifetime, onAnswered = onAnswered
    )

    private fun verifyNoAppAnnouncement() = verifyBlocking(persistenceLayer, never()) {
        insertPumpTherapyEventIfNewByTimestamp(any(), any(), any(), any(), anyOrNull(), any())
    }

    private fun verifyNoPumpAnnouncement() = verifyBlocking(pumpSync, never()) {
        insertTherapyEventIfNewWithTimestamp(any(), any(), anyOrNull(), anyOrNull(), any(), any())
    }

    private fun cards(): List<AapsNotification> = notificationManager.notifications.value.filter { it.id == NotificationId.ALERT }

    private fun card(): AapsNotification = cards().single()

    @Test
    fun `a critical alert is an urgent card that rings, and opens the alarm screen`() {
        sut.raise(alert())

        assertThat(card().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(systemPlatform.soundingKey).isEqualTo(card().instanceKey)
        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion")
    }

    @Test
    fun `a new alert is announced once with the time the pump raised it`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        scope.runCurrent()

        verifyBlocking(pumpSync) {
            insertTherapyEventIfNewWithTimestamp(eq(500L), eq(TE.Type.ANNOUNCEMENT), anyOrNull(), anyOrNull(), eq(GenericPump), eq("serial"))
        }
        verifyNoAppAnnouncement()
    }

    /** The app's own alarm is the app's record, with its own time: not filed under the pump (`_docs/ALARMS.md`). */
    @Test
    fun `an alert of the app is announced as the app's own, not under the pump`() {
        sut.raise(alert(source = "aaps", origin = AlertOrigin.APP, key = "bolus", lifetime = AlertLifetime.EVENT))
        scope.runCurrent()

        val written = argumentCaptor<TE>()
        verifyBlocking(persistenceLayer) {
            insertPumpTherapyEventIfNewByTimestamp(written.capture(), any(), any(), eq(Sources.Aaps), anyOrNull(), any())
        }
        assertThat(written.firstValue.type).isEqualTo(TE.Type.ANNOUNCEMENT)
        assertThat(written.firstValue.timestamp).isEqualTo(500L)
        verifyNoPumpAnnouncement()
    }

    /** A client writes none: it would reach Nightscout and come back to the master as a second announcement. */
    @Test
    fun `a client writes no announcement`() {
        whenever(config.APS).thenReturn(false)

        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.raise(alert(source = "aaps", origin = AlertOrigin.APP, key = "bolus", lifetime = AlertLifetime.EVENT))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
    }

    /**
     * "Create announcements from errors" off: the user wants no announcements in Nightscout, from any alert. A pump
     * alert that is not CRITICAL and every alert of the app write nothing; a pump fault is written as a note, see below.
     */
    @Test
    fun `no announcement when the user turned announcements from errors off`() {
        whenever(preferences.get(BooleanKey.NsClientCreateAnnouncementsFromErrors)).thenReturn(false)

        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.raise(alert(source = "aaps", origin = AlertOrigin.APP, key = "bolus", lifetime = AlertLifetime.EVENT))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
        // The alert itself is not changed by it
        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion", "bolus")
    }

    /**
     * A pump fault always leaves a record. With announcements off it is a note: in the care portal
     * and in Nightscout, but no follower rings for it.
     */
    @Test
    fun `a pump fault is written as a note when announcements from errors are off`() {
        whenever(preferences.get(BooleanKey.NsClientCreateAnnouncementsFromErrors)).thenReturn(false)

        sut.raise(alert())
        scope.runCurrent()

        val note = argumentCaptor<String>()
        verifyBlocking(pumpSync) {
            insertTherapyEventIfNewWithTimestamp(eq(500L), eq(TE.Type.NOTE), note.capture(), anyOrNull(), eq(GenericPump), eq("serial"))
        }
        assertThat(note.firstValue).isNotEmpty()
        verifyBlocking(pumpSync, never()) {
            insertTherapyEventIfNewWithTimestamp(any(), eq(TE.Type.ANNOUNCEMENT), anyOrNull(), anyOrNull(), any(), any())
        }
        verifyNoAppAnnouncement()
    }

    /**
     * A restart raises the same occurrence again, with the same time. If the setting changed in between, the record
     * of the first raise has the other type, and the insert would not see it: no second record is written.
     */
    @Test
    fun `a pump fault raised again after a restart is not written a second time`() {
        sut.raise(alert())
        scope.runCurrent()
        val note = argumentCaptor<String>()
        verifyBlocking(pumpSync) {
            insertTherapyEventIfNewWithTimestamp(eq(500L), eq(TE.Type.ANNOUNCEMENT), note.capture(), anyOrNull(), any(), any())
        }
        // The announcement of the first raise is in the database; the user turns the setting off and the app restarts
        val written = TE(timestamp = 500L, type = TE.Type.ANNOUNCEMENT, note = note.firstValue, glucoseUnit = GlucoseUnit.MGDL)
        runBlocking { whenever(persistenceLayer.getTherapyEventDataFromToTime(500L, 500L)).thenReturn(listOf(written)) }
        whenever(preferences.get(BooleanKey.NsClientCreateAnnouncementsFromErrors)).thenReturn(false)
        val restarted = newAlerts()

        restarted.raise(alert())
        scope.runCurrent()

        verifyBlocking(pumpSync, never()) {
            insertTherapyEventIfNewWithTimestamp(any(), eq(TE.Type.NOTE), anyOrNull(), anyOrNull(), any(), any())
        }
    }

    /** The loop writes the announcement of carbs required itself, under its own setting: the core writes none. */
    @Test
    fun `carbs required writes no announcement of the core`() {
        sut.raise(alert(key = CoreAlert.CARBS_REQUIRED.key, severity = AlertSeverity.WARNING, kind = CoreAlert.CARBS_REQUIRED))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
    }

    /** Every phone raises its own BG alarm from the same readings: an announcement would make a client hear it twice. */
    @Test
    fun `a BG alarm writes no announcement`() {
        sut.raise(alert(key = "low", severity = AlertSeverity.WARNING, kind = BgAlert.LOW))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
    }

    /** Its record is already in Nightscout: written again, it would come back as a new announcement. */
    @Test
    fun `an alert from Nightscout writes no announcement`() {
        sut.raise(alert(key = "announcement.1", severity = AlertSeverity.WARNING, lifetime = AlertLifetime.EVENT, kind = NightscoutAlert.ANNOUNCEMENT))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
    }

    // ---- the user's choice per kind (`_docs/ALARMS.md`, section 6) ------------------------------

    private val occlusion = TestKind("pump", AlertOrigin.PUMP, "occlusion")

    private fun verifyPumpAnnouncement() = verifyBlocking(pumpSync) {
        insertTherapyEventIfNewWithTimestamp(eq(500L), eq(TE.Type.ANNOUNCEMENT), anyOrNull(), anyOrNull(), any(), any())
    }

    @Test
    fun `a silent kind shows a card with no sound and no alarm screen, and is still announced`() {
        sut.setChoice(occlusion, AlertChoice.SILENT)

        sut.raise(alert(kind = occlusion))
        scope.runCurrent()

        // Not the alarm tier: an URGENT card is only the card of an alert that rings
        assertThat(card().level).isEqualTo(NotificationLevel.IMPORTANT)
        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).isEmpty()
        assertThat(sut.sounding).isNull()
        verifyPumpAnnouncement()
    }

    @Test
    fun `an alert of a kind that is off shows nothing, but stays active and is announced`() {
        sut.setChoice(occlusion, AlertChoice.OFF)

        sut.raise(alert(kind = occlusion))
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.screens).isEmpty()
        // Its raiser still sees it, and resolves it as any other
        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion")
        verifyPumpAnnouncement()
    }

    @Test
    fun `a protected kind rings whatever was chosen`() {
        val stopped = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)
        sut.setChoice(stopped, AlertChoice.OFF)

        sut.raise(alert(kind = stopped))

        assertThat(sut.choices.value).isEmpty()
        assertThat(card().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).containsExactly("occlusion")
    }

    @Test
    fun `a choice changed while the alert is active applies at once`() {
        sut.raise(alert(kind = occlusion))
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)

        sut.setChoice(occlusion, AlertChoice.OFF)
        assertThat(cards()).isEmpty()

        // Rings as a new alert does: sound with nothing on the screen to answer it would be worse
        sut.setChoice(occlusion, AlertChoice.RING)
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).containsExactly("occlusion", "occlusion")
        assertThat(sut.choices.value).isEmpty()
    }

    /** The alarm is answered, then its kind is made Silent in the alert settings, and later set back to Ring. */
    @Test
    fun `an answered alert stays quiet when its kind is set back to ring`() {
        sut.raise(alert(kind = occlusion))
        sut.silence("pump", "occlusion")
        sut.setChoice(occlusion, AlertChoice.SILENT)

        sut.setChoice(occlusion, AlertChoice.RING)

        assertThat(card().sound).isNull()
        assertThat(sut.sounding).isNull()
        assertThat(alertPlatform.screens).containsExactly("occlusion")
    }

    @Test
    fun `the same choice again does not ring again`() {
        sut.raise(alert(kind = occlusion))

        sut.setChoice(occlusion, AlertChoice.RING)

        assertThat(alertPlatform.screens).containsExactly("occlusion")
    }

    @Test
    fun `the choices are kept for the next start`() {
        sut.setChoice(occlusion, AlertChoice.SILENT)

        val restarted = newAlerts()
        assertThat(restarted.choices.value).containsExactly(occlusion.id, AlertChoice.SILENT)
        restarted.raise(alert(kind = occlusion))
        assertThat(card().sound).isNull()
    }

    /**
     * A low that became an urgent low under the same key: the platform's booked re-ring and chime of the low go before
     * the urgent low shows, or iOS showed the low's old BG next to it later (2026-11-26).
     */
    @Test
    fun `a new occurrence takes back what the platform holds for the old one`() {
        sut.raise(alert(key = "low", severity = AlertSeverity.WARNING, raisedAt = 500L))
        sut.snooze("pump", "low", 30)
        alertPlatform.calls.clear()

        sut.raise(alert(key = "low", severity = AlertSeverity.CRITICAL, raisedAt = 600L))

        assertThat(alertPlatform.calls).containsAtLeast("withdrawn:low", "screen:low").inOrder()
        // The new occurrence is not silenced by the old one's silence
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    // ---- groups and exceptions (decided 2026-11-26) -------------------------------------------------

    private val reminder = TestKind("pump", AlertOrigin.PUMP, "reminder", group = AlertGroup.PUMP_ACTION)
    private fun reminderAlert() = alert(key = "reminder", kind = reminder)

    @Test
    fun `a kind follows the choice of its group`() {
        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.SILENT)

        sut.raise(reminderAlert())

        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).isEmpty()
    }

    @Test
    fun `a group changed while its alert is active applies at once`() {
        sut.raise(reminderAlert())

        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.OFF)

        assertThat(cards()).isEmpty()
    }

    /** "Pump, needs action: Off", but this one reminder rings: an exception wins, also when it is Ring. */
    @Test
    fun `an exception wins over its group, also as Ring`() {
        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.OFF)
        sut.setChoice(reminder, AlertChoice.RING)

        sut.raise(reminderAlert())

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(sut.choices.value).containsExactly(AlertGroup.PUMP_ACTION.id, AlertChoice.OFF, reminder.id, AlertChoice.RING)
    }

    @Test
    fun `an exception set to Ring is kept for the next start`() {
        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.SILENT)
        sut.setChoice(reminder, AlertChoice.RING)

        assertThat(newAlerts().choices.value).containsExactly(AlertGroup.PUMP_ACTION.id, AlertChoice.SILENT, reminder.id, AlertChoice.RING)
    }

    @Test
    fun `a removed exception follows its group again at once`() {
        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.OFF)
        sut.setChoice(reminder, AlertChoice.RING)
        sut.raise(reminderAlert())

        sut.clearChoice(reminder)

        assertThat(cards()).isEmpty()
        assertThat(sut.choices.value).containsExactly(AlertGroup.PUMP_ACTION.id, AlertChoice.OFF)
    }

    /** A kind with no group set back to Ring is just a kind that rings: nothing is kept for it. */
    @Test
    fun `a kind with no group set to Ring keeps no entry`() {
        sut.setChoice(CoreAlert.CARBS_NOT_SAVED, AlertChoice.SILENT)

        sut.setChoice(CoreAlert.CARBS_NOT_SAVED, AlertChoice.RING)

        assertThat(sut.choices.value).isEmpty()
    }

    @Test
    fun `a protected group always rings`() {
        sut.setChoice(AlertGroup.PUMP_CRITICAL, AlertChoice.OFF)

        sut.raise(alert(kind = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true, group = AlertGroup.PUMP_CRITICAL)))

        assertThat(sut.choices.value).isEmpty()
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    // ---- vibrate only (decided 2026-11-26) ------------------------------------------------------------

    /** As Ring, alarm screen and urgent card included, but the phone and the watch only vibrate, until it is answered. */
    @Test
    fun `an alarm of a kind set to vibrate rings without sound`() {
        sut.setChoice(occlusion, AlertChoice.VIBRATE)

        sut.raise(alert(kind = occlusion))

        assertThat(card().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(card().vibrateOnly).isTrue()
        // Still set: it owns the alarm slot, and it is the fallback where the phone cannot vibrate
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(systemPlatform.vibrates).isTrue()
        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(sut.sounding?.key).isEqualTo("occlusion")
    }

    @Test
    fun `a warning of a kind set to vibrate chimes by vibration`() {
        sut.setChoice(occlusion, AlertChoice.VIBRATE)

        sut.raise(alert(kind = occlusion, severity = AlertSeverity.WARNING))

        assertThat(alertPlatform.chimes).containsExactly("occlusion")
        assertThat(alertPlatform.chimeVibrations).containsExactly(true)
    }

    @Test
    fun `a group set to vibrate makes its kinds vibrate`() {
        sut.setChoice(AlertGroup.PUMP_ACTION, AlertChoice.VIBRATE)

        sut.raise(reminderAlert())

        assertThat(card().vibrateOnly).isTrue()
    }

    /** Settings brought from another phone: a phone that cannot vibrate rings rather than stays quiet. */
    @Test
    fun `vibrate rings on a phone that cannot vibrate`() {
        alertPlatform.vibrator = false
        sut.setChoice(occlusion, AlertChoice.VIBRATE)

        sut.raise(alert(kind = occlusion))

        assertThat(card().vibrateOnly).isFalse()
        assertThat(systemPlatform.vibrates).isFalse()
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    @Test
    fun `a paused kind set to vibrate is silent while the pause lasts`() {
        sut.setChoice(BgAlert.LOW, AlertChoice.VIBRATE)
        sut.pause(listOf(BgAlert.LOW), now + 60 * 60_000L)

        sut.raise(bgLow())

        assertThat(card().sound).isNull()
        assertThat(card().vibrateOnly).isFalse()
    }

    @Test
    fun `a kind of a group plays the sound of its group`() {
        sut.setSound(AlertGroup.PUMP_ACTION, AlertSound.Bundled(AlarmSound.ERROR))

        sut.raise(reminderAlert())

        assertThat(card().sound).isEqualTo(AlarmSound.ERROR)
    }

    @Test
    fun `the test of a kind of a group plays the sound of its group`() {
        sut.setSound(AlertGroup.PUMP_ACTION, AlertSound.Bundled(AlarmSound.BOLUS_ERROR))

        sut.test(reminder, AlertSeverity.CRITICAL)

        verify(soundPlayer).play(eq(AlarmSound.BOLUS_ERROR), any(), eq(true), eq(null))
    }

    @Test
    fun `an info alert is not announced`() {
        sut.raise(alert(severity = AlertSeverity.INFO))
        scope.runCurrent()

        verifyNoPumpAnnouncement()
        verifyNoAppAnnouncement()
    }

    @Test
    fun `the same occurrence raised again does not ring again`() {
        sut.raise(alert())
        sut.raise(alert())

        assertThat(cards()).hasSize(1)
        assertThat(alertPlatform.screens).hasSize(1)
    }

    /**
     * Worse now - a rule changed from Warning to Alarm while its alert is on: it rings as a new occurrence would. Before,
     * the URGENT card played the alarm with no alarm screen to answer it (iOS, 2026-11-27).
     */
    @Test
    fun `the same occurrence raised as worse rings with its alarm screen`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        assertThat(alertPlatform.screens).isEmpty()

        sut.raise(alert(severity = AlertSeverity.CRITICAL))

        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    /** Better now: the card changes, and it does not ring again. */
    @Test
    fun `the same occurrence raised as less bad does not ring again`() {
        sut.raise(alert(severity = AlertSeverity.CRITICAL))

        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(alertPlatform.chimes).isEmpty()
        assertThat(card().level).isEqualTo(NotificationLevel.IMPORTANT)
    }

    /** Worse while silenced: the silence the user gave holds. */
    @Test
    fun `the same occurrence raised as worse while silenced stays silent`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.silence("pump", "occlusion", 30)

        sut.raise(alert(severity = AlertSeverity.CRITICAL))

        assertThat(alertPlatform.screens).isEmpty()
        assertThat(card().sound).isNull()
    }

    @Test
    fun `a new occurrence of the same key rings again`() {
        sut.raise(alert(raisedAt = 500L))
        sut.raise(alert(raisedAt = 600L))

        assertThat(cards()).hasSize(1)
        assertThat(alertPlatform.screens).hasSize(2)
    }

    @Test
    fun `silence stops the sound for 30 minutes and keeps the card`() {
        sut.raise(alert())

        sut.silence("pump", "occlusion")

        assertThat(card().sound).isNull()
        assertThat(card().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(systemPlatform.soundingKey).isNull()
        assertThat(alertPlatform.snoozes).containsExactly("occlusion" to now + Alerts.SILENCE_MINUTES * 60_000L)
        assertThat(sut.active.value).hasSize(1)
    }

    /** The length the user picked on the alarm screen (`_docs/ALARMS.md`, step 1d). */
    @Test
    fun `silence lasts the length the user picked`() {
        sut.raise(alert(kind = occlusion))

        sut.silence("pump", "occlusion", 120)

        assertThat(alertPlatform.snoozes).containsExactly("occlusion" to now + 120 * 60_000L)
    }

    @Test
    fun `a protected kind is silenced for 30 minutes at most`() {
        val stopped = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)
        sut.raise(alert(kind = stopped))

        sut.silence("pump", "occlusion", 240)

        assertThat(alertPlatform.snoozes).containsExactly("occlusion" to now + Alerts.PROTECTED_SILENCE_MAX_MINUTES * 60_000L)
    }

    @Test
    fun `the alarm screen offers a protected kind only the short silences`() {
        val stopped = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)

        // One button each, one tap (decided 2026-11-26)
        assertThat(Alerts.silenceLengths(occlusion)).containsExactly(15, 30, 60).inOrder()
        assertThat(Alerts.silenceLengths(stopped)).containsExactly(15, 30).inOrder()
        assertThat(Alerts.silenceLengths(occlusion)).contains(Alerts.SILENCE_MINUTES)
    }

    @Test
    fun `when the silence ends an alert still active rings again`() {
        sut.raise(alert())
        sut.silence("pump", "occlusion")

        now += Alerts.SILENCE_MINUTES * 60_000L
        scope.advanceTimeBy(Alerts.SILENCE_MINUTES * 60_000L + 1)

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(systemPlatform.soundingKey).isEqualTo(card().instanceKey)
        assertThat(alertPlatform.screens).hasSize(2)
        assertThat(alertPlatform.withdrawals).contains("occlusion")
    }

    /** A silence keeps the card of an alert that lasts. The card says until when: without it the silence looked as if it did nothing. */
    @Test
    fun `a silenced card says until when and the line goes when the silence ends`() {
        whenever(dateUtil.timeString(now + 60 * 60_000L)).thenReturn("01:25")
        whenever(rh.gs(eq(CoreUiStrings.alarm_silenced_until), anyVararg())).thenReturn("Silenced until 01:25")
        whenever(rh.gs(eq(CoreUiStrings.alarm_card_silenced), anyVararg())).thenReturn("occlusion, silenced")
        sut.raise(alert())
        assertThat(card().text).isEqualTo("occlusion")

        sut.silence("pump", "occlusion", 60)

        assertThat(card().text).isEqualTo("occlusion, silenced")
        verify(rh, atLeastOnce()).gs(CoreUiStrings.alarm_card_silenced, "occlusion", "Silenced until 01:25")
        verify(rh, atLeastOnce()).gs(CoreUiStrings.alarm_silenced_until, "01:25")
        assertThat(sut.silenceNote("pump", "occlusion")).isEqualTo("Silenced until 01:25")

        now += 60 * 60_000L
        sut.checkSilences()

        assertThat(card().text).isEqualTo("occlusion")
        assertThat(sut.silenceNote("pump", "occlusion")).isNull()
    }

    /** The bell of the overview reads it: quiet while every card is silenced. */
    @Test
    fun `the card of an alert is marked silenced until the silence ends`() {
        sut.raise(alert())
        assertThat(card().alertCard?.silenced).isFalse()

        sut.silence("pump", "occlusion", 15)
        assertThat(card().alertCard?.silenced).isTrue()

        pass(15)
        assertThat(card().alertCard?.silenced).isFalse()
    }

    /** It makes no sound at the end, but its card must not say "Silenced until 01:25" after 01:25. */
    @Test
    fun `the end of a silence clears the mark of a silent kind too, without a sound`() {
        sut.setChoice(occlusion, AlertChoice.SILENT)
        sut.raise(alert(kind = occlusion))
        sut.silence("pump", "occlusion", 15)
        assertThat(card().alertCard?.silenced).isTrue()

        pass(15)

        assertThat(card().alertCard?.silenced).isFalse()
        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).isEmpty()
        assertThat(alertPlatform.ringing).isEmpty()
    }

    @Test
    fun `a platform wake ends a silence that is over, also when the timer is late`() {
        sut.raise(alert())
        sut.silence("pump", "occlusion")

        now += Alerts.SILENCE_MINUTES * 60_000L
        sut.checkSilences()

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    @Test
    fun `a silence survives a restart and holds for the same occurrence`() {
        sut.raise(alert(raisedAt = 500L))
        sut.silence("pump", "occlusion")
        notificationManager.dismiss(NotificationId.ALERT)

        // A new process: a new instance, the same stored preferences.
        now += 60_000L
        val restarted = newAlerts()
        restarted.raise(alert(raisedAt = 500L))

        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).hasSize(1)
    }

    @Test
    fun `a stored silence does not hold for a new occurrence`() {
        sut.raise(alert(raisedAt = 500L))
        sut.silence("pump", "occlusion")
        notificationManager.dismiss(NotificationId.ALERT)

        val restarted = newAlerts()
        restarted.raise(alert(raisedAt = 900L))

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).hasSize(2)
    }

    @Test
    fun `resolve removes the card, stops the sound and forgets the silence`() {
        sut.raise(alert())
        sut.silence("pump", "occlusion")

        sut.resolve("pump", "occlusion")

        assertThat(cards()).isEmpty()
        assertThat(systemPlatform.soundingKey).isNull()
        assertThat(sut.active.value).isEmpty()
        assertThat(alertPlatform.withdrawals).contains("occlusion")
        assertThat(storedSilences).isEqualTo("[]")
    }

    @Test
    fun `resolveAll ends only the alerts of that source`() {
        sut.raise(alert(key = "a", source = "one"))
        sut.raise(alert(key = "b", source = "two"))

        sut.resolveAll("one")

        assertThat(sut.active.value.map { it.key }).containsExactly("b")
        assertThat(cards()).hasSize(1)
    }

    /** A safety kind keeps its card for as long as it lasts. */
    @Test
    fun `a card cleared by another alarm screen comes back silenced`() {
        sut.raise(alert(kind = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)))
        scope.runCurrent()

        // OK on the alarm screen of some other alarm clears every ringing card.
        notificationManager.muteAllAlarms()
        scope.runCurrent()

        assertThat(card().sound).isNull()
        assertThat(sut.active.value).hasSize(1)
        assertThat(alertPlatform.snoozes).hasSize(1)
    }

    @Test
    fun `an info alert with no action that the user dismissed stays dismissed`() {
        sut.raise(alert(severity = AlertSeverity.INFO))
        scope.runCurrent()

        notificationManager.dismiss(NotificationId.ALERT)
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(sut.active.value).hasSize(1)
    }

    @Test
    fun `a warning is an important card with one sound and no alarm screen`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(card().level).isEqualTo(NotificationLevel.IMPORTANT)
        assertThat(card().sound).isNull()
        assertThat(alertPlatform.chimes).containsExactly("occlusion")
        assertThat(alertPlatform.screens).isEmpty()
    }

    /** On iOS the removal of each old card lost the race with the new one, and the old cards stayed in the tray. */
    @Test
    fun `the same occurrence again with nothing new does not post its card again`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        val first = card().instanceKey

        repeat(4) { sut.raise(alert(severity = AlertSeverity.WARNING)) }

        assertThat(card().instanceKey).isEqualTo(first)
        assertThat(alertPlatform.chimes).containsExactly("occlusion")
    }

    @Test
    fun `the same occurrence with a new text posts its card again without ringing`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        val first = card().instanceKey

        sut.raise(Alert(kind = TestKind("pump", AlertOrigin.PUMP, "occlusion"), key = "occlusion", severity = AlertSeverity.WARNING,
                        title = TextRef.Literal("occlusion"), text = TextRef.Literal("now 5 g"), raisedAt = 500L))

        assertThat(card().instanceKey).isNotEqualTo(first)
        assertThat(alertPlatform.chimes).containsExactly("occlusion")
    }

    /** The re-ring of a silenced alert is booked with its text; a new text must reach the booking (iOS showed an old BG). */
    @Test
    fun `a silenced alert with a new text books its re-ring again`() {
        val kind = TestKind("pump", AlertOrigin.PUMP, "occlusion")
        sut.raise(Alert(kind = kind, key = "occlusion", severity = AlertSeverity.WARNING, title = TextRef.Literal("occlusion"),
                        text = TextRef.Literal("BG 136"), raisedAt = 500L))
        sut.silence("pump", "occlusion", 15)
        val booked = alertPlatform.snoozes.size

        sut.raise(Alert(kind = kind, key = "occlusion", severity = AlertSeverity.WARNING, title = TextRef.Literal("occlusion"),
                        text = TextRef.Literal("BG 170"), raisedAt = 500L))

        assertThat(alertPlatform.snoozes).hasSize(booked + 1)
        assertThat(alertPlatform.snoozes.last()).isEqualTo("occlusion" to now + 15 * 60_000L)
        assertThat(alertPlatform.chimes).containsExactly("occlusion")
    }

    @Test
    fun `a silenced alert raised again with nothing new is not booked again`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.silence("pump", "occlusion", 15)
        val booked = alertPlatform.snoozes.size

        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(alertPlatform.snoozes).hasSize(booked)
    }

    /** iOS starts the app for a tap on a notification left from before; the tap comes before the raiser raises again. */
    @Test
    fun `a silence tapped before the alert is raised again holds when it is raised`() {
        sut.silence("pump", "occlusion", 15)

        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(alertPlatform.chimes).isEmpty()
        assertThat(card().sound).isNull()
        assertThat(sut.silencedUntil("pump", "occlusion")).isEqualTo(now + 15 * 60_000L)
    }

    @Test
    fun `a silence tapped long before the raise is not used`() {
        sut.silence("pump", "occlusion", 15)
        now += 3 * 60_000L

        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(alertPlatform.chimes).containsExactly("occlusion")
        assertThat(sut.silencedUntil("pump", "occlusion")).isEqualTo(0L)
    }

    @Test
    fun `a silence tapped before the raise is used once`() {
        sut.silence("pump", "occlusion", 15)
        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.resolve("pump", "occlusion")

        sut.raise(alert(severity = AlertSeverity.WARNING, raisedAt = 900L))

        assertThat(alertPlatform.chimes).containsExactly("occlusion")
    }

    @Test
    fun `a silence tapped before the raise of a protected kind is short`() {
        sut.silence("pump", "occlusion", 240)

        sut.raise(alert(severity = AlertSeverity.WARNING, kind = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)))

        assertThat(sut.silencedUntil("pump", "occlusion")).isEqualTo(now + Alerts.PROTECTED_SILENCE_MAX_MINUTES * 60_000L)
    }

    /** Named by its level, a warning reached the phone's tray and the watch as "Info". */
    @Test
    fun `the card is announced with the alert's own title`() {
        sut.raise(alert(key = "low", severity = AlertSeverity.WARNING))

        assertThat(card().alarmTitle).isEqualTo("low")
    }

    /** The system notification shows the title above its text: the text must not start with it again. */
    @Test
    fun `the system notification gets the alert's text alone`() {
        sut.raise(Alert(kind = TestKind("pump", AlertOrigin.PUMP, "low"), key = "low", severity = AlertSeverity.WARNING,
                        title = TextRef.Literal("Low"), text = TextRef.Literal("BG 67 mg/dL"), raisedAt = 500L))

        assertThat(card().systemBody).isEqualTo("BG 67 mg/dL")
        assertThat(card().text).isNotEqualTo("BG 67 mg/dL")
    }

    @Test
    fun `an alert with no text has an empty system notification text`() {
        sut.raise(alert(key = "low", severity = AlertSeverity.WARNING))

        assertThat(card().systemBody).isEmpty()
    }

    @Test
    fun `a title the caller gave is kept`() {
        sut.raise(
            Alert(
                kind = TestKind("aaps", AlertOrigin.APP, "bolus"), key = "bolus", severity = AlertSeverity.CRITICAL,
                title = TextRef.Literal("bolus failed"), raisedAt = 500L, notificationTitle = "AAPS"
            )
        )

        assertThat(card().alarmTitle).isEqualTo("AAPS")
    }

    @Test
    fun `an info alert is a normal card with no sound`() {
        sut.raise(alert(severity = AlertSeverity.INFO))

        assertThat(card().level).isEqualTo(NotificationLevel.NORMAL)
        assertThat(alertPlatform.chimes).isEmpty()
        assertThat(alertPlatform.screens).isEmpty()
    }

    @Test
    fun `the card button runs the action and silences the alert`() {
        var runs = 0
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { runs++; true }))

        card().actions.single().action()
        scope.runCurrent()

        assertThat(runs).isEqualTo(1)
        assertThat(card().sound).isNull()
        verify(eventBus, never()).send(any<EventShowSnackbar>())
    }

    @Test
    fun `an action the pump did not confirm says so`() {
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { false }))

        sut.act("pump", "occlusion")
        scope.runCurrent()

        // The same bus also carries the watch events of the notification list.
        val sent = argumentCaptor<Event>()
        verify(eventBus, atLeastOnce()).send(sent.capture())
        val snackbars = sent.allValues.filterIsInstance<EventShowSnackbar>()
        assertThat(snackbars).hasSize(1)
        assertThat(snackbars.single().type).isEqualTo(EventShowSnackbar.Type.Error)
    }

    /**
     * A pump needs some seconds for the action: a pod connects first. Seen on a real Omnipod Dash pod (2026-12-11):
     * two presses 0.7 seconds apart started the silence twice, the command queue refused the second one, and the
     * user got "action failed" although the first press had worked.
     */
    @Test
    fun `a second press while the action runs does not start it again`() {
        var runs = 0
        val answer = CompletableDeferred<Boolean>()
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { runs++; answer.await() }))

        sut.act("pump", "occlusion")
        scope.runCurrent()
        sut.act("pump", "occlusion")
        scope.runCurrent()

        assertThat(runs).isEqualTo(1)
        answer.complete(true)
        scope.runCurrent()
        verify(eventBus, never()).send(any<EventShowSnackbar>())
    }

    @Test
    fun `after an action that failed the next press runs it again`() {
        var runs = 0
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { runs++; false }))

        sut.act("pump", "occlusion")
        scope.runCurrent()
        sut.act("pump", "occlusion")
        scope.runCurrent()

        assertThat(runs).isEqualTo(2)
    }

    @Test
    fun `after an action that threw the next press runs it again`() {
        var runs = 0
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { runs++; error("no link") }))

        sut.act("pump", "occlusion")
        scope.runCurrent()
        sut.act("pump", "occlusion")
        scope.runCurrent()

        assertThat(runs).isEqualTo(2)
    }

    @Test
    fun `an alert that ended during its action and came back can be acted on`() {
        var runs = 0
        val answer = CompletableDeferred<Boolean>()
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { runs++; answer.await() }))
        sut.act("pump", "occlusion")
        scope.runCurrent()
        // The pump dropped the alert before the action came back, and reports it again later.
        sut.resolve("pump", "occlusion")
        sut.raise(alert(raisedAt = 900L, action = AlertAction(TextRef.Literal("Clear")) { runs++; true }))

        sut.act("pump", "occlusion")
        scope.runCurrent()

        assertThat(runs).isEqualTo(2)
        answer.complete(true)
        scope.runCurrent()
    }

    /** With no sign that the action runs, its button was pressed a second time (the same real pod, 2026-12-11). */
    @Test
    fun `the button of the card is off while the action runs and on again when it failed`() {
        val answer = CompletableDeferred<Boolean>()
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { answer.await() }))
        assertThat(card().actions.single().enabled).isTrue()

        card().actions.single().action()
        scope.runCurrent()

        assertThat(card().actions.single().enabled).isFalse()
        assertThat(sut.acting.value).containsExactly("pump" to "occlusion")

        answer.complete(false)
        scope.runCurrent()

        assertThat(card().actions.single().enabled).isTrue()
        assertThat(sut.acting.value).isEmpty()
        // Still silenced: an action that failed does not make the alert ring again
        assertThat(card().sound).isNull()
    }

    @Test
    fun `an alert that ends during its action is not shown as acting`() {
        val answer = CompletableDeferred<Boolean>()
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { answer.await() }))
        sut.act("pump", "occlusion")
        scope.runCurrent()

        sut.resolve("pump", "occlusion")

        assertThat(sut.acting.value).isEmpty()
        answer.complete(true)
        scope.runCurrent()
        assertThat(cards()).isEmpty()
    }

    /** Its card is not posted again for the action, and its action is quick: "+5 min" on the "time to eat" timer. */
    @Test
    fun `the card of an event alert keeps its button on while its action runs`() {
        val answer = CompletableDeferred<Boolean>()
        sut.raise(
            alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, action = AlertAction(TextRef.Literal("+5 min")) { answer.await() })
        )

        sut.act("aaps", "eat-reminder")
        scope.runCurrent()

        assertThat(card().actions.single().enabled).isTrue()
        assertThat(sut.acting.value).containsExactly("aaps" to "eat-reminder")
        answer.complete(true)
        scope.runCurrent()
        assertThat(cards()).isEmpty()
    }

    // ---------------------------------------------------------------------------------------------
    // An EVENT alert: the user's answer is the end of it
    // ---------------------------------------------------------------------------------------------

    /**
     * The difference the lifetime makes. A pump's alert is a condition the pump still holds, so silence only quiets
     * it; one of the app's own - a bolus that failed - is over once the user has read it, and bringing it back half
     * an hour later would be telling them about something they already dealt with.
     */
    @Test
    fun `silencing an event alert ends it`() {
        sut.raise(alert(key = "bolus-error", source = "aaps", lifetime = AlertLifetime.EVENT))

        sut.silence("aaps", "bolus-error")

        assertThat(sut.active.value).isEmpty()
        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.withdrawals).containsExactly("bolus-error")
    }

    @Test
    fun `silencing a condition alert keeps it, quieted`() {
        sut.raise(alert())

        sut.silence("pump", "occlusion")

        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion")
        assertThat(card().sound).isNull()
    }

    /** Mute 5 min on an event alert is still a delay, not the end: that is what Silence is for. */
    @Test
    fun `snoozing an event alert keeps it and schedules the re-ring`() {
        sut.raise(alert(key = "bolus-error", source = "aaps", lifetime = AlertLifetime.EVENT))

        sut.snooze("aaps", "bolus-error", 5)

        assertThat(sut.active.value.map { it.key }).containsExactly("bolus-error")
        assertThat(card().sound).isNull()
        assertThat(alertPlatform.snoozes.map { it.second }).containsExactly(now + 5 * 60_000L)
    }

    /**
     * The card going away is the user's answer, however they gave it - a swipe, Mute on the notification, "mute all
     * alarms". For an event that is the end of it; a condition comes back without sound, which the test above this
     * one covers for the pump case.
     */
    @Test
    fun `an event alert whose card is removed is over`() {
        sut.raise(alert(key = "bolus-error", source = "aaps", lifetime = AlertLifetime.EVENT))
        notificationManager.muteAllAlarms()
        scope.runCurrent()

        assertThat(sut.active.value).isEmpty()
        assertThat(cards()).isEmpty()
    }

    /** The pump still holds it, and it is a safety kind, so the card comes back - silenced, not ringing. */
    @Test
    fun `a condition alert whose card is removed comes back without sound`() {
        sut.raise(alert(kind = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true)))
        notificationManager.muteAllAlarms()
        scope.runCurrent()

        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion")
        assertThat(card().sound).isNull()
    }

    /** Carbs required could not be cleared: its card came back at once (2026-11-25). Dismiss means "not now". */
    @Test
    fun `a dismissed card of a kind that may be silenced stays away until its silence ends`() {
        sut.raise(alert(key = "carbs", source = "aaps", severity = AlertSeverity.WARNING))
        scope.runCurrent()

        notificationManager.dismiss(NotificationId.ALERT)
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(sut.active.value.map { it.key }).containsExactly("carbs")
        assertThat(sut.silencedUntil("aaps", "carbs")).isEqualTo(now + Alerts.SILENCE_MINUTES * 60_000L)
        assertThat(alertPlatform.withdrawals).contains("carbs")
        assertThat(alertPlatform.snoozes.last()).isEqualTo("carbs" to now + Alerts.SILENCE_MINUTES * 60_000L)
    }

    @Test
    fun `a hidden card comes back with the ring when the silence ends`() {
        sut.raise(alert(key = "carbs", source = "aaps", severity = AlertSeverity.WARNING))
        scope.runCurrent()
        notificationManager.dismiss(NotificationId.ALERT)
        scope.runCurrent()

        now += Alerts.SILENCE_MINUTES * 60_000L
        scope.advanceTimeBy(Alerts.SILENCE_MINUTES * 60_000L + 1)

        assertThat(cards()).hasSize(1)
        assertThat(alertPlatform.chimes).containsExactly("carbs", "carbs")
    }

    /** A new value while hidden must not bring the card back early; the booked re-ring takes the new text. */
    @Test
    fun `a hidden card stays hidden when its text changes and its re-ring is booked again`() {
        val kind = TestKind("aaps", AlertOrigin.APP, "carbs")
        sut.raise(Alert(kind = kind, key = "carbs", severity = AlertSeverity.WARNING, title = TextRef.Literal("carbs"), text = TextRef.Literal("42 g"), raisedAt = 500L))
        scope.runCurrent()
        notificationManager.dismiss(NotificationId.ALERT)
        scope.runCurrent()
        val booked = alertPlatform.snoozes.size

        sut.raise(Alert(kind = kind, key = "carbs", severity = AlertSeverity.WARNING, title = TextRef.Literal("carbs"), text = TextRef.Literal("44 g"), raisedAt = 500L))
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.snoozes).hasSize(booked + 1)
    }

    /**
     * An event's action is the answer, so a success ends it. "+5 min" on the "time to eat" timer moves the timer and
     * the reminder is done; the same button failing has to leave the alarm exactly as it was, because the user still
     * has to eat.
     */
    @Test
    fun `an event action that succeeds ends the alert`() {
        sut.raise(alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, action = AlertAction(TextRef.Literal("+5 min")) { true }))

        sut.act("aaps", "eat-reminder")
        scope.runCurrent()

        assertThat(sut.active.value).isEmpty()
    }

    @Test
    fun `an event action that fails leaves the alert ringing`() {
        sut.raise(alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, action = AlertAction(TextRef.Literal("+5 min")) { false }))

        sut.act("aaps", "eat-reminder")
        scope.runCurrent()

        assertThat(sut.active.value.map { it.key }).containsExactly("eat-reminder")
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    /** Silence on the alarm screen is the user's answer: the raiser hears of it once, however often it is tapped. */
    @Test
    fun `silencing an event runs its answer once`() {
        var answers = 0
        sut.raise(alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))

        sut.silence("aaps", "eat-reminder")
        sut.silence("aaps", "eat-reminder")

        assertThat(answers).isEqualTo(1)
        assertThat(sut.active.value).isEmpty()
    }

    /** A swipe, or Mute on the watch or the notification, takes the card away: that is an answer too. */
    @Test
    fun `an event whose card is removed runs its answer`() {
        var answers = 0
        sut.raise(alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))

        notificationManager.muteAllAlarms()
        scope.runCurrent()

        assertThat(answers).isEqualTo(1)
    }

    /** The raiser ending it is not the user's answer: the timer's own Stop and +5 min resolve its alarm this way. */
    @Test
    fun `an event its raiser resolves does not run its answer`() {
        var answers = 0
        sut.raise(alert(key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))

        sut.resolve("aaps", "eat-reminder")
        scope.runCurrent()

        assertThat(answers).isEqualTo(0)
    }

    /** "+5 min" moves the timer: the answer would stop the timer it has just moved. */
    @Test
    fun `an event its own action ends does not run its answer`() {
        var answers = 0
        sut.raise(
            alert(
                key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT,
                action = AlertAction(TextRef.Literal("+5 min")) { true }, onAnswered = { answers++ }
            )
        )

        sut.act("aaps", "eat-reminder")
        scope.runCurrent()

        assertThat(sut.active.value).isEmpty()
        assertThat(answers).isEqualTo(0)
    }

    /**
     * The button pressed in the notification list, as `NotificationBottomSheet` does it: the action, and then the card
     * is taken away. The action waits, so the card goes while it runs, as with the real timer. Taken as the answer, the
     * card going away ran onAnswered, so "+5 min" could stop the timer it had just moved (2026-12-12).
     */
    private fun pressInNotificationList() {
        val card = card()
        card.actions.single().action()
        notificationManager.dismiss(NotificationHandle(card.instanceKey))
    }

    @Test
    fun `an event action pressed in the notification list does not run its answer`() {
        var answers = 0
        val answer = CompletableDeferred<Boolean>()
        sut.raise(
            alert(
                key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT,
                action = AlertAction(TextRef.Literal("+5 min")) { answer.await() }, onAnswered = { answers++ }
            )
        )

        pressInNotificationList()
        scope.runCurrent()
        answer.complete(true)
        scope.runCurrent()

        assertThat(answers).isEqualTo(0)
        assertThat(sut.active.value).isEmpty()
    }

    @Test
    fun `an event action pressed in the notification list that fails brings its card back`() {
        var answers = 0
        val answer = CompletableDeferred<Boolean>()
        sut.raise(
            alert(
                key = "eat-reminder", source = "aaps", lifetime = AlertLifetime.EVENT,
                action = AlertAction(TextRef.Literal("+5 min")) { answer.await() }, onAnswered = { answers++ }
            )
        )

        pressInNotificationList()
        scope.runCurrent()
        answer.complete(false)
        scope.runCurrent()

        assertThat(answers).isEqualTo(0)
        assertThat(sut.active.value.map { it.key }).containsExactly("eat-reminder")
        // Still ringing: the user still has to eat
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    /** A pump's alert is silenced while its step runs: the pump takes its time, and the driver resolves it. */
    @Test
    fun `a condition action silences the alert while it runs`() {
        sut.raise(alert(action = AlertAction(TextRef.Literal("Deactivate")) { true }))

        sut.act("pump", "occlusion")
        scope.runCurrent()

        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion")
        assertThat(card().sound).isNull()
    }

    // ---------------------------------------------------------------------------------------------
    // Which alert is ringing
    // ---------------------------------------------------------------------------------------------

    /** For the watch's Mute and the Mute action, which cannot name an alert. */
    @Test
    fun `the newest ringing alert is the sounding one`() {
        sut.raise(alert(key = "first", raisedAt = 500L))
        sut.raise(alert(key = "second", raisedAt = 600L))

        assertThat(sut.sounding?.key).isEqualTo("second")
    }

    /** Mute must act on the alarm that the user hears. That is urgent low, also when a newer alarm rings. */
    @Test
    fun `an alert that breaks through Do Not Disturb stays the sounding one when a newer one rings`() {
        sut.raise(Alert(kind = occlusion, key = "low", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), raisedAt = 500L, breakThroughDnd = true))
        sut.raise(alert(key = "newer", raisedAt = 600L))

        assertThat(sut.sounding?.key).isEqualTo("low")
        assertThat(systemPlatform.breaksThrough).isTrue()
    }

    @Test
    fun `an alert set to vibrate is not the sounding one while another plays a sound`() {
        sut.setChoice(TestKind("pump", AlertOrigin.PUMP, "vibrates"), AlertChoice.VIBRATE)
        sut.raise(alert(key = "loud", raisedAt = 500L))
        sut.raise(alert(key = "vibrates", raisedAt = 600L))

        assertThat(sut.sounding?.key).isEqualTo("loud")
        assertThat(systemPlatform.vibrates).isFalse()
    }

    /**
     * A BG alarm gets a new text with each reading, and its sound must continue. Before #5702 the sound stopped between
     * the old card and the new card. It then started again at the quiet start of its volume ramp.
     */
    @Test
    fun `a new text on a ringing alert does not stop its sound`() {
        sut.raise(Alert(kind = occlusion, key = "low", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), text = TextRef.Literal("BG 54"), raisedAt = 500L))

        sut.raise(Alert(kind = occlusion, key = "low", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), text = TextRef.Literal("BG 53"), raisedAt = 500L))

        assertThat(systemPlatform.silences).isEqualTo(0)
        assertThat(systemPlatform.soundingKey).isEqualTo(card().instanceKey)
    }

    @Test
    fun `a silenced alert is not the sounding one`() {
        sut.raise(alert(key = "only"))
        sut.snooze("pump", "only", 5)

        assertThat(sut.sounding).isNull()
    }

    @Test
    fun `nothing ringing means no sounding alert`() {
        assertThat(sut.sounding).isNull()
    }

    // ---------------------------------------------------------------------------------------------
    // The alarm screen of the alert that rings next (#5703)
    // ---------------------------------------------------------------------------------------------

    /** Two alarms, the screen shows the second one. What happens to it then is up to the test. */
    private fun twoAlarms(action: AlertAction? = null) {
        sut.raise(alert(key = "first", raisedAt = 500L, source = "cgm"))
        sut.raise(alert(key = "second", raisedAt = 600L, action = action))
        scope.runCurrent()
        assertThat(alertPlatform.screens).containsExactly("first", "second").inOrder()
        alertPlatform.screens.clear()
    }

    /** The screen of the second alarm replaced the screen of the first. The phone then rang with no screen to answer it. */
    @Test
    fun `silencing the alarm on the screen opens the screen of the one that still rings`() {
        twoAlarms()

        sut.silence("pump", "second")

        assertThat(alertPlatform.screens).containsExactly("first")
        assertThat(sut.sounding?.key).isEqualTo("first")
    }

    @Test
    fun `every way an alarm goes quiet opens the screen of the one that still rings`() {
        val second = TestKind("pump", AlertOrigin.PUMP, "second")
        val ways = mapOf<String, () -> Unit>(
            "silence" to { sut.silence("pump", "second", 5) },
            "dismiss" to { sut.dismiss("pump", "second") },
            "snooze of its raiser" to { sut.snooze("pump", "second", 5) },
            "resolve" to { sut.resolve("pump", "second") },
            "resolve all of its source" to { sut.resolveAll("pump") },
            "pause" to { sut.pause(listOf(second), now + 60 * 60_000L) },
            "silent" to { sut.setChoice(second, AlertChoice.SILENT) },
            "dismissed on another phone" to {
                sut.applySharedSilence(SharedSilence(source = "pump", key = "second", until = now + 30 * 60_000L, sentAt = now))
            },
            "swiped away" to {
                notificationManager.dismiss(NotificationHandle(cards().single { it.text == "second" }.instanceKey))
                scope.runCurrent()
            }
        )
        ways.forEach { (name, goQuiet) ->
            // Each way from the start: what the one before stored would quiet the alarm already
            storedSilences = "[]"
            storedChoices = "{}"
            storedPauses = "{}"
            setUp()
            alertPlatform.screens.clear()
            twoAlarms()

            goQuiet()

            assertThat(alertPlatform.screens.map { "$name: $it" }).containsExactly("$name: first")
        }
    }

    /** The screen shows the second alarm: the user is dealing with that one. */
    @Test
    fun `silencing an alarm that is not on the screen opens nothing`() {
        twoAlarms()

        sut.silence("cgm", "first")

        assertThat(alertPlatform.screens).isEmpty()
    }

    @Test
    fun `when every alarm is muted at once no screen opens`() {
        twoAlarms()

        notificationManager.muteAllAlarms()
        scope.runCurrent()

        assertThat(alertPlatform.screens).isEmpty()
    }

    /** The order of the screens is the order of the sound: urgent low first, then the newest. */
    @Test
    fun `the next screen is the one of the alarm that is heard`() {
        sut.raise(Alert(kind = occlusion, key = "low", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), raisedAt = 500L, breakThroughDnd = true))
        sut.raise(alert(key = "newer", raisedAt = 600L))
        sut.raise(alert(key = "newest", raisedAt = 700L))
        alertPlatform.screens.clear()

        sut.silence("pump", "newest")
        sut.silence("pump", "low")
        sut.silence("pump", "newer")

        assertThat(alertPlatform.screens).containsExactly("low", "newer").inOrder()
    }

    /** A plugin that failed has the sound, but no alarm screen. The alert that rings under it still needs its own. */
    @Test
    fun `a card that is not an alert does not hide the next alarm`() {
        twoAlarms()
        notificationManager.post(NotificationId.PLUGIN_WORK_FAILED, "failed", sound = AlarmSound.ALARM)

        sut.silence("pump", "second")

        assertThat(alertPlatform.screens).containsExactly("first")
    }

    @Test
    fun `a warning and a silenced alarm get no screen when the alarm on the screen goes quiet`() {
        sut.raise(alert(key = "warning", severity = AlertSeverity.WARNING))
        sut.raise(alert(key = "silenced"))
        sut.silence("pump", "silenced")
        sut.raise(alert(key = "shown", raisedAt = 600L))
        alertPlatform.screens.clear()

        sut.silence("pump", "shown")

        assertThat(alertPlatform.screens).isEmpty()
    }

    /** The screen shows the progress of the action, and then its result. No other alarm must replace it before that. */
    @Test
    fun `an action that runs keeps its screen, the next alarm opens after it`() {
        val answer = CompletableDeferred<Boolean>()
        twoAlarms(action = AlertAction(TextRef.Literal("Deactivate")) { answer.await() })

        sut.act("pump", "second")
        scope.runCurrent()
        assertThat(alertPlatform.screens).isEmpty()

        answer.complete(true)
        scope.runCurrent()
        assertThat(alertPlatform.screens).containsExactly("first")
    }

    @Test
    fun `an action that failed keeps its screen until the user closes it`() {
        twoAlarms(action = AlertAction(TextRef.Literal("Deactivate")) { false })

        sut.act("pump", "second")
        scope.runCurrent()
        assertThat(alertPlatform.screens).isEmpty()

        sut.silence("pump", "second")
        assertThat(alertPlatform.screens).containsExactly("first")
    }

    /** A BG alarm takes its silence from its rule: a silence with no length picked uses it (_docs/ALARMS.md, step 2). */
    @Test
    fun `a silence with no length picked uses the alert's own`() {
        sut.raise(Alert(kind = occlusion, key = "occlusion", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), raisedAt = 500L, silenceMinutes = 15))

        sut.silence("pump", "occlusion")

        assertThat(alertPlatform.snoozes).containsExactly("occlusion" to now + 15 * 60_000L)
    }

    /** Urgent low rings in Do Not Disturb whatever the user's override says: the platform is told so. */
    @Test
    fun `an alert that breaks through Do Not Disturb tells the sound owner`() {
        sut.raise(Alert(kind = occlusion, key = "occlusion", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("low"), raisedAt = 500L, breakThroughDnd = true))

        assertThat(systemPlatform.breaksThrough).isTrue()
    }

    // ---- booked alerts (`_docs/ALARMS.md`, step 1e) ---------------------------------------------

    /** An automation reminder: a kind the catalogue knows, so a booking read back finds it again. */
    private fun reminder() = alert(
        key = "automation-timer", source = "aaps", origin = AlertOrigin.APP, lifetime = AlertLifetime.EVENT, kind = CoreAlert.AUTOMATION_ALARM
    )

    private val minute = 60_000L

    @Test
    fun `a booked alert rings at its time and not before`() {
        assertThat(sut.schedule(reminder(), now + minute)).isTrue()
        assertThat(alertPlatform.bookings).containsKey("automation-timer")

        scope.advanceTimeBy(minute / 2)
        scope.runCurrent()
        assertThat(cards()).isEmpty()

        now += minute
        scope.advanceTimeBy(minute / 2 + 1)
        scope.runCurrent()

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).containsExactly("automation-timer")
        // The time of the booking is the time of the occurrence, also for its announcement
        assertThat(sut.active.value.single().raisedAt).isEqualTo(now)
        assertThat(alertPlatform.bookings).isEmpty()
    }

    @Test
    fun `a booking taken back does not ring`() {
        sut.schedule(reminder(), now + minute)

        sut.unschedule("aaps", "automation-timer")
        now += minute
        scope.advanceTimeBy(minute + 1)
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.bookings).isEmpty()
        assertThat(storedBookings).isEqualTo("[]")
    }

    /** The process ended before the time; the platform's alarm starts a new one, which finds the saved booking. */
    @Test
    fun `a booking rings also after the process ended`() {
        sut.schedule(reminder(), now + minute)

        val restarted = newAlerts()
        now += minute
        restarted.fireDue()
        scope.runCurrent()

        assertThat(card().level).isEqualTo(NotificationLevel.URGENT)
        assertThat(restarted.active.value.single().key).isEqualTo("automation-timer")
    }

    /** The phone was off: a reminder for something long past is no use. */
    @Test
    fun `a booking found long after its time is dropped`() {
        sut.schedule(reminder(), now + minute)

        val restarted = newAlerts()
        now += minute + (Alerts.LATE_LIMIT_MINUTES + 1) * minute
        restarted.fireDue()
        scope.runCurrent()

        assertThat(cards()).isEmpty()
        assertThat(storedBookings).isEqualTo("[]")
    }

    @Test
    fun `a booking the phone cannot book is not kept`() {
        alertPlatform.canBook = false

        assertThat(sut.schedule(reminder(), now + minute)).isFalse()

        assertThat(storedBookings).isEqualTo("[]")
    }

    /** iOS rings a booking by itself; a kind the user made silent must not. */
    @Test
    fun `a booking of a silent kind books no sound`() {
        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.SILENT)

        sut.schedule(reminder(), now + minute)

        assertThat(alertPlatform.bookings["automation-timer"]).isEqualTo((now + minute) to false)
    }

    /** Off is not shown: nothing may come on the phone's screen at the booked time either (iOS showed a silent card). */
    @Test
    fun `a booking of a kind that is off books nothing on the phone`() {
        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.OFF)

        assertThat(sut.schedule(reminder(), now + minute)).isTrue()

        assertThat(alertPlatform.bookings).isEmpty()
        // The core's own timer still raises it, and it is not shown
        now += minute
        scope.advanceTimeBy(minute + 1)
        scope.runCurrent()
        assertThat(sut.active.value.single().key).isEqualTo("automation-timer")
        assertThat(cards()).isEmpty()
    }

    /** The phone holds what was booked with the old choice: a change books it again as it is now. */
    @Test
    fun `a choice change books a booking again`() {
        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.OFF)
        sut.schedule(reminder(), now + minute)

        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.SILENT)
        assertThat(alertPlatform.bookings["automation-timer"]).isEqualTo((now + minute) to false)

        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.RING)
        assertThat(alertPlatform.bookings["automation-timer"]).isEqualTo((now + minute) to true)

        sut.setChoice(CoreAlert.AUTOMATION_ALARM, AlertChoice.OFF)
        assertThat(alertPlatform.bookings).isEmpty()
    }

    // ---- a kind that is off until the user turns it on (missed BG readings, 2026-11-26) ------------

    private fun stale() = Alert(kind = BgAlert.STALE, key = "stale", severity = AlertSeverity.CRITICAL, title = BgAlert.STALE.title, raisedAt = 500L)

    @Test
    fun `missed BG readings is off until the user turns it on`() {
        sut.raise(stale())

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.screens).isEmpty()
    }

    /** Ring is not its default, so it is stored; Off is, so it is not. */
    @Test
    fun `turning missed BG readings on stores Ring, and off removes it`() {
        sut.setChoice(BgAlert.STALE, AlertChoice.RING)
        assertThat(sut.choices.value).containsExactly(BgAlert.STALE.id, AlertChoice.RING)

        sut.raise(stale())
        assertThat(alertPlatform.screens).containsExactly("stale")

        sut.setChoice(BgAlert.STALE, AlertChoice.OFF)
        assertThat(sut.choices.value).isEmpty()
    }

    // ---- pauses (step 2d) ---------------------------------------------------------------------------

    @Test
    fun `a paused kind shows its card with no sound and no alarm screen`() {
        val a = alert()
        sut.pause(listOf(a.kind), now + 60 * 60_000L)

        sut.raise(a)

        assertThat(card().sound).isNull()
        assertThat(card().level).isEqualTo(NotificationLevel.IMPORTANT)
        assertThat(alertPlatform.screens).isEmpty()
        // The end of the pause is booked: it rings then, also when the app does not run
        assertThat(alertPlatform.snoozes).containsExactly("occlusion" to now + 60 * 60_000L)
    }

    @Test
    fun `pausing a ringing kind quiets it at once`() {
        val a = alert()
        sut.raise(a)

        sut.pause(listOf(a.kind), now + 60 * 60_000L)

        assertThat(card().sound).isNull()
        assertThat(sut.sounding).isNull()
    }

    @Test
    fun `when the pause ends what is still on rings`() {
        val a = alert()
        sut.pause(listOf(a.kind), now + 60 * 60_000L)
        sut.raise(a)

        now += 60 * 60_000L
        sut.checkSilences()

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(sut.pauses.value).isEmpty()
    }

    /** An alarm is silenced for 1 h and its kind is paused for 1 h. Before #5703 the alarm rang twice at the end. */
    @Test
    fun `a silence and a pause that end together ring once`() {
        val alarm = alert(key = "alarm")
        val warning = alert(key = "warning", severity = AlertSeverity.WARNING)
        listOf(alarm, warning).forEach {
            sut.raise(it)
            sut.silence("pump", it.key, 60)
        }
        sut.pause(listOf(alarm.kind, warning.kind), now + 60 * 60_000L)
        alertPlatform.screens.clear()
        alertPlatform.chimes.clear()

        now += 60 * 60_000L
        sut.checkSilences()

        assertThat(alertPlatform.screens).containsExactly("alarm")
        assertThat(alertPlatform.chimes).containsExactly("warning")
        assertThat(sut.silencedUntil("pump", "alarm")).isEqualTo(0L)
        assertThat(sut.sounding?.key).isEqualTo("alarm")
    }

    /** The pause that ends is of another kind: the silence rings on its own. */
    @Test
    fun `a silence that ends together with the pause of another kind rings`() {
        val silenced = alert(key = "silenced")
        sut.raise(silenced)
        sut.silence("pump", "silenced", 60)
        sut.pause(listOf(TestKind("pump", AlertOrigin.PUMP, "other")), now + 60 * 60_000L)
        alertPlatform.screens.clear()

        now += 60 * 60_000L
        sut.checkSilences()

        assertThat(alertPlatform.screens).containsExactly("silenced")
    }

    @Test
    fun `resume rings at once`() {
        val a = alert()
        sut.pause(listOf(a.kind), now + 60 * 60_000L)
        sut.raise(a)

        sut.resume(listOf(a.kind))

        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(sut.pauses.value).isEmpty()
    }

    /**
     * The pause moved the silenced alert's booked re-ring to the pause end. Resumed early, it is booked at the end of the
     * user's silence again; else it rang late when the app did not run (16 minutes on iOS, 2026-11-27).
     */
    @Test
    fun `resume books a silenced alert again at the end of its silence`() {
        val a = alert()
        sut.raise(a)
        sut.silence("pump", "occlusion", 15)
        sut.pause(listOf(a.kind), now + 30 * 60_000L)
        assertThat(alertPlatform.snoozes.last()).isEqualTo("occlusion" to now + 30 * 60_000L)

        sut.resume(listOf(a.kind))

        assertThat(alertPlatform.snoozes.last()).isEqualTo("occlusion" to now + 15 * 60_000L)
        // Still silenced: no second alarm screen
        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(card().sound).isNull()
    }

    /** A silence the user gave holds after the pause: the pause end does not ring over it. */
    @Test
    fun `a silence longer than the pause still holds when the pause ends`() {
        val a = alert()
        sut.raise(a)
        sut.silence("pump", "occlusion", 120)
        sut.pause(listOf(a.kind), now + 60 * 60_000L)

        now += 60 * 60_000L
        sut.checkSilences()

        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).containsExactly("occlusion")
    }

    @Test
    fun `a protected kind is never paused`() {
        val a = alert(kind = TestKind("pump", AlertOrigin.PUMP, "occlusion", isProtected = true))
        sut.pause(listOf(a.kind), now + 60 * 60_000L)

        sut.raise(a)

        assertThat(sut.pauses.value).isEmpty()
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    @Test
    fun `a pause survives a restart, an ended one does not`() {
        val a = alert()
        sut.pause(listOf(a.kind), now + 60 * 60_000L)

        val restarted = newAlerts()
        assertThat(restarted.pauses.value).containsExactly(a.kind.id, now + 60 * 60_000L)

        now += 61 * 60_000L
        assertThat(newAlerts().pauses.value).isEmpty()
    }

    @Test
    fun `silencedUntil tells the end of a silence, and 0 when there is none`() {
        sut.raise(alert())
        assertThat(sut.silencedUntil("pump", "occlusion")).isEqualTo(0L)

        sut.silence("pump", "occlusion", 60)

        assertThat(sut.silencedUntil("pump", "occlusion")).isEqualTo(now + 60 * 60_000L)
        assertThat(sut.silencedUntil("pump", "other")).isEqualTo(0L)
    }

    // ---- sounds and the test (step 2e) --------------------------------------------------------------

    @Test
    fun `a kind's chosen sound rings instead of the alert's own`() {
        val a = alert()
        sut.setSound(a.kind, AlertSound.Bundled(AlarmSound.URGENT_ALARM))

        sut.raise(a)

        assertThat(card().sound).isEqualTo(AlarmSound.URGENT_ALARM)
    }

    @Test
    fun `a warning chimes with the chosen sound`() {
        val a = alert(severity = AlertSeverity.WARNING)
        sut.setSound(a.kind, AlertSound.Bundled(AlarmSound.ERROR))

        sut.raise(a)

        assertThat(alertPlatform.chimeSounds).containsExactly(AlarmSound.ERROR)
    }

    @Test
    fun `the sound choice survives a restart, and null brings the alert's own back`() {
        val a = alert()
        sut.setSound(a.kind, AlertSound.Bundled(AlarmSound.ERROR))
        assertThat(newAlerts().sounds.value).containsExactly(a.kind.id, AlertSound.Bundled(AlarmSound.ERROR))

        sut.setSound(a.kind, null)
        sut.raise(a)

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    /** The user asked for the test: in Do Not Disturb, with the override off, they would hear nothing and not know why. */
    @Test
    fun `the test plays the alarm sound for a few seconds, also in Do Not Disturb`() {
        val kind = TestKind("pump", AlertOrigin.PUMP, "occlusion")
        sut.setSound(kind, AlertSound.Bundled(AlarmSound.BOLUS_ERROR))

        assertThat(sut.test(kind, AlertSeverity.CRITICAL)).isTrue()

        verify(soundPlayer).play(eq(AlarmSound.BOLUS_ERROR), any(), eq(true), eq(null))
        scope.advanceTimeBy(Alerts.TEST_SECONDS * 1000L + 1)
        verify(soundPlayer).stop(any())
        // A test is not an alert: no card, no announcement
        assertThat(cards()).isEmpty()
        verifyNoPumpAnnouncement()
    }

    @Test
    fun `the test of a warning chimes, also in Do Not Disturb`() {
        val kind = TestKind("pump", AlertOrigin.PUMP, "occlusion")

        sut.test(kind, AlertSeverity.WARNING)

        assertThat(alertPlatform.chimeSounds).containsExactly(AlarmSound.ALARM)
        assertThat(alertPlatform.chimeBreaksThrough).containsExactly(true)
        assertThat(alertPlatform.chimeVibrations).containsExactly(false)
    }

    /** The Test of a row set to Vibrate does what the row does: it vibrates for a few seconds, with no sound. */
    @Test
    fun `the test of vibrate vibrates for a few seconds`() {
        val kind = TestKind("pump", AlertOrigin.PUMP, "occlusion")

        assertThat(sut.test(kind, AlertSeverity.CRITICAL, vibrate = true)).isTrue()

        verify(soundPlayer).vibrate(eq(AlarmSound.ALARM), any())
        verify(soundPlayer, never()).play(any(), any(), any(), anyOrNull())
        scope.advanceTimeBy(Alerts.TEST_SECONDS * 1000L + 1)
        verify(soundPlayer).stop(any())
    }

    @Test
    fun `the test of vibrate as a warning vibrates once`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.WARNING, vibrate = true)

        assertThat(alertPlatform.chimeVibrations).containsExactly(true)
    }

    /** As a real alert: a phone that cannot vibrate plays the sound. */
    @Test
    fun `the test of vibrate plays the sound where the phone cannot vibrate`() {
        alertPlatform.vibrator = false

        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL, vibrate = true)

        verify(soundPlayer).play(eq(AlarmSound.ALARM), any(), eq(true), eq(null))
        verify(soundPlayer, never()).vibrate(any(), any())
    }

    /** The player plays one sound at a time: a test while an alarm rings would stop the alarm. */
    @Test
    fun `no test while an alarm is sounding`() {
        sut.raise(alert())

        assertThat(sut.test(TestKind("pump", AlertOrigin.PUMP, "other"), AlertSeverity.CRITICAL)).isFalse()

        verify(soundPlayer, never()).play(any(), any(), any(), anyOrNull())
    }

    /** A card that is not an alert uses the same player, for example the card of a plugin that failed (#5702). */
    @Test
    fun `no test while a card that is not an alert is sounding`() {
        notificationManager.post(NotificationId.PLUGIN_WORK_FAILED, "failed", sound = AlarmSound.ALARM)

        assertThat(sut.test(TestKind("pump", AlertOrigin.PUMP, "other"), AlertSeverity.CRITICAL)).isFalse()

        verify(soundPlayer, never()).play(any(), any(), any(), anyOrNull())
    }

    // ---- the test of an alarm shows as an alarm: its notification here and the alarm on the watch -----

    /** What this phone told the watch, in order. The same bus also carries the watch events of the notification list. */
    private fun watchEvents(): List<EventData> {
        val sent = argumentCaptor<Event>()
        verify(eventBus, atLeast(0)).send(sent.capture())
        return sent.allValues.filterIsInstance<EventMobileToWear>().map { it.payload }
    }

    private fun testSeconds() = scope.advanceTimeBy(Alerts.TEST_SECONDS * 1000L + 1)

    /** Before, only the sound played: nothing on the screen and nothing on the watch, so a user could not test the watch. */
    @Test
    fun `the test of an alarm shows its notification and the alarm on the watch, and takes both back`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL)

        assertThat(alertPlatform.testsShown).containsExactly(Alerts.TEST_KEY)
        val ringing = watchEvents().single() as EventData.AlarmRinging
        assertThat(ringing.title).isEqualTo("occlusion")
        assertThat(ringing.source).isEqualTo("pump")
        assertThat(ringing.key).isEqualTo(Alerts.TEST_KEY)
        assertThat(ringing.vibrateOnly).isFalse()
        // The watch shows Silence for an alarm with no answers of its own
        assertThat(ringing.dismiss).isFalse()
        assertThat(ringing.silenceMinutes).isEmpty()

        testSeconds()

        assertThat(alertPlatform.withdrawals).containsExactly(Alerts.TEST_KEY)
        assertThat(watchEvents().last()).isInstanceOf(EventData.AlarmStopped::class.java)
    }

    @Test
    fun `the test of an alarm set to vibrate only vibrates on the watch`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL, vibrate = true)

        assertThat((watchEvents().single() as EventData.AlarmRinging).vibrateOnly).isTrue()
    }

    @Test
    fun `an answer on the watch ends the test at once, and nothing is kept for it`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL)

        sut.silence("pump", Alerts.TEST_KEY, null)

        verify(soundPlayer).stop(any())
        assertThat(alertPlatform.withdrawals).containsExactly(Alerts.TEST_KEY)
        assertThat(watchEvents().last()).isInstanceOf(EventData.AlarmStopped::class.java)
        // Its timer ends nothing a second time
        testSeconds()
        verify(soundPlayer).stop(any())
        assertThat(watchEvents().filterIsInstance<EventData.AlarmStopped>()).hasSize(1)
    }

    @Test
    fun `dismiss on the watch also ends the test`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL)

        sut.dismiss("pump", Alerts.TEST_KEY)

        verify(soundPlayer).stop(any())
        assertThat(watchEvents().last()).isInstanceOf(EventData.AlarmStopped::class.java)
    }

    /** The watch shows the real alarm now: a stop at the end of the test would take it away. */
    @Test
    fun `a real alarm that starts during the test keeps the watch`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "other"), AlertSeverity.CRITICAL)
        sut.raise(alert())
        scope.runCurrent()

        testSeconds()

        assertThat(watchEvents().filterIsInstance<EventData.AlarmStopped>()).isEmpty()
        assertThat((watchEvents().last() as EventData.AlarmRinging).key).isEqualTo("occlusion")
    }

    /**
     * The timer of the first test would cut the second one short. Between two alarms the watch gets no stop: the two
     * messages can arrive in the other order, and then the new alarm is taken away.
     */
    @Test
    fun `a new test ends the one before, and the watch gets no stop between two alarms`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.CRITICAL)
        scope.advanceTimeBy(3_000L)

        sut.test(TestKind("pump", AlertOrigin.PUMP, "other"), AlertSeverity.CRITICAL)

        verify(soundPlayer).stop(any())
        scope.advanceTimeBy(3_000L)
        // The timer of the first test is gone
        verify(soundPlayer).stop(any())
        assertThat(watchEvents().map { it::class }).containsExactly(EventData.AlarmRinging::class, EventData.AlarmRinging::class).inOrder()

        testSeconds()

        assertThat(watchEvents().last()).isInstanceOf(EventData.AlarmStopped::class.java)
    }

    /** A real warning does not go to the watch either. */
    @Test
    fun `the test of a warning tells the watch nothing`() {
        sut.test(TestKind("pump", AlertOrigin.PUMP, "occlusion"), AlertSeverity.WARNING)

        testSeconds()

        assertThat(watchEvents()).isEmpty()
        assertThat(alertPlatform.testsShown).isEmpty()
        assertThat(alertPlatform.withdrawals).containsExactly(Alerts.TEST_KEY)
    }

    // ---- the BG alarm sounds ------------------------------------------------------------------------

    @Test
    fun `a BG sound chosen for the lows survives a restart and rings`() {
        sut.setSound(AlertGroup.BG_LOWS, AlertSound.Bundled(AlarmSound.BG_LOW_ACOUSTIC_MEDIUM))
        assertThat(newAlerts().sounds.value).containsExactly(AlertGroup.BG_LOWS.id, AlertSound.Bundled(AlarmSound.BG_LOW_ACOUSTIC_MEDIUM))

        sut.raise(bgLow())

        assertThat(card().sound).isEqualTo(AlarmSound.BG_LOW_ACOUSTIC_MEDIUM)
    }

    /** "Low" would be wrong: glucose falls fast, it is not low. */
    @Test
    fun `a voice chosen for the lows says falling fast when that rings`() {
        sut.setSound(AlertGroup.BG_LOWS, AlertSound.Bundled(AlarmSound.BG_LOW_VOICE_AMY))

        sut.raise(bg(BgAlert.FALLING_FAST, lowStage))

        assertThat(card().sound).isEqualTo(AlarmSound.BG_FALLING_FAST_VOICE_AMY)
    }

    // ---- a phone ringtone (step 2e-2) ---------------------------------------------------------------

    private val ringtone = AlertSound.Ringtone("content://media/internal/audio/media/42", "Beep")

    @Test
    fun `a chosen ringtone rings, with the alert's own sound as its fallback`() {
        val a = alert()
        sut.setSound(a.kind, ringtone)

        sut.raise(a)

        assertThat(card().ringtoneUri).isEqualTo(ringtone.uri)
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    @Test
    fun `a warning chimes with the chosen ringtone`() {
        val a = alert(severity = AlertSeverity.WARNING)
        sut.setSound(a.kind, ringtone)

        sut.raise(a)

        assertThat(alertPlatform.chimeRingtones).containsExactly(ringtone.uri)
    }

    @Test
    fun `a ringtone choice survives a restart`() {
        val a = alert()
        sut.setSound(a.kind, ringtone)

        assertThat(newAlerts().sounds.value).containsExactly(a.kind.id, ringtone)
    }

    @Test
    fun `the test plays the chosen ringtone`() {
        val kind = TestKind("pump", AlertOrigin.PUMP, "occlusion")
        sut.setSound(kind, ringtone)

        sut.test(kind, AlertSeverity.CRITICAL)

        verify(soundPlayer).play(eq(AlarmSound.ALARM), any(), eq(true), eq(ringtone.uri))
    }

    @Test
    fun `an unreadable stored sound is left out, the others stay`() {
        storedSounds = """{"a":"NO_SUCH_SOUND","b":"ERROR","c":{"uri":"u"}}"""

        assertThat(newAlerts().sounds.value).containsExactly("b", AlertSound.Bundled(AlarmSound.ERROR))
    }

    // ---- Dismiss goes to every phone, Silence stays here (decided 2026-12-17) -----------------------

    /** The one BG alarm, as the BG rules raise it. Its stages are those of a low below 70, an urgent low and a high over 180. */
    private fun bg(kind: BgAlert, stage: AlertStage, severity: AlertSeverity = stage.severity, raisedAt: Long = 500L, text: String? = null) = Alert(
        kind = kind, key = "low", severity = severity, title = TextRef.Literal(kind.id), text = text?.let { TextRef.Literal(it) }, raisedAt = raisedAt,
        silenceMinutes = kind.silenceMinutes, stage = stage
    )

    private val lowStage = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(6000, 930))
    private val urgentStage = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(7000, 1000))
    private val highStage = AlertStage(AlertSeverity.CRITICAL, high = AlertStage.Depth(2000, 180))
    private val fallingFromHighStage = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(4300, 0), high = AlertStage.Depth(2000, 180))

    private fun bgLow(raisedAt: Long = 500L, text: String? = null) = bg(BgAlert.LOW, lowStage, raisedAt = raisedAt, text = text)
    private fun bgUrgentLow() = bg(BgAlert.URGENT_LOW, urgentStage)
    private fun bgHigh() = bg(BgAlert.HIGH, highStage)

    /** From another phone: the BG alarm was dismissed there, at [stage]. */
    private fun dismissedElsewhere(minutes: Int = 30, sentAt: Long = now, stage: AlertStage = lowStage) =
        SharedSilence(BgAlert.SOURCE, "low", until = now + minutes * 60_000L, sentAt = sentAt, stage = stage)

    private fun assertRings() {
        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(0L)
        assertThat(sut.alarmScreen.value).isEqualTo(BgAlert.SOURCE to "low")
        assertThat(alertPlatform.ringingKeys).containsExactly("low")
    }

    private fun assertDismissed() {
        assertThat(cards()).isEmpty()
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(alertPlatform.ringing).isEmpty()
    }

    private fun minutesFromNow(minutes: Int): Long = now + minutes * 60_000L

    /** The time passes, for the stored silences and for the timers. */
    private fun pass(minutes: Int) {
        now += minutes * 60_000L
        scope.advanceTimeBy(minutes * 60_000L + 1)
    }

    @Test
    fun `on the master a dismissed alarm goes away and is kept for the clients`() {
        sut.raise(bgLow())

        sut.dismiss(BgAlert.SOURCE, "low")

        assertThat(cards()).isEmpty()
        assertThat(systemPlatform.soundingKey).isNull()
        assertThat(sut.alarmScreen.value).isNull()
        val shared = SharedSilence.parse(storedShared).single()
        assertThat(shared.until).isEqualTo(minutesFromNow(30))
        assertThat(shared.stage).isEqualTo(lowStage)
        assertThat(link.sent).isEmpty()
    }

    /** Here first, never waiting for the way round: a client out of reach must still stop ringing. */
    @Test
    fun `on a client a dismissed alarm goes away at once and the master is told`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(bgLow())

        sut.dismiss(BgAlert.SOURCE, "low")

        assertThat(cards()).isEmpty()
        assertThat(link.sent.single().until).isEqualTo(minutesFromNow(30))
        assertThat(link.sent.single().stage).isEqualTo(lowStage)
        assertThat(storedShared).isEqualTo("[]")
    }

    @Test
    fun `a silence is never sent to another phone`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(bgLow())

        sut.silence(BgAlert.SOURCE, "low", 30)
        sut.silence(BgAlert.SOURCE, "low")
        sut.silenceAll()

        assertThat(card().sound).isNull()
        assertThat(link.sent).isEmpty()
        assertThat(storedShared).isEqualTo("[]")
    }

    /** A pump's alarm rings on the master only, so there is no other phone to tell. */
    @Test
    fun `only a BG alarm is dismissed on the other phones, and only with the link on`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(alert())
        sut.dismiss("pump", "occlusion")
        assertThat(link.sent).isEmpty()

        link.on = false
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        assertThat(link.sent).isEmpty()
        assertThat(cards()).isEmpty()
    }

    /** What the phone badge on the Dismiss button says has to be what Dismiss does. */
    @Test
    fun `Dismiss is for every phone only for a BG alarm and only with the link on`() {
        sut.raise(bgLow())
        sut.raise(alert())
        val cards = cards().mapNotNull { it.alertCard }.associateBy { it.source }

        assertThat(sut.dismissesEverywhere(BgAlert.SOURCE)).isTrue()
        assertThat(sut.dismissesEverywhere("pump")).isFalse()
        assertThat(cards.getValue(BgAlert.SOURCE).dismissesEverywhere()).isTrue()
        assertThat(cards.getValue("pump").dismissesEverywhere()).isFalse()

        // Asked again each time: the card on the screen is older than the change
        link.on = false
        assertThat(sut.dismissesEverywhere(BgAlert.SOURCE)).isFalse()
        assertThat(cards.getValue(BgAlert.SOURCE).dismissesEverywhere()).isFalse()
    }

    @Test
    fun `a dismissed alarm that is still there rings again after its usual time`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")
        assertThat(sut.active.value).hasSize(1)

        pass(30)

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(alertPlatform.screens).containsExactly("low", "low")
        assertThat(alertPlatform.ringingKeys).containsExactly("low")
    }

    @Test
    fun `a dismissed alarm stays away when its text changes and after a restart`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        sut.raise(bgLow(text = "3.4"))
        assertThat(cards()).isEmpty()

        val restarted = newAlerts()
        restarted.raise(bgLow())
        assertThat(cards()).isEmpty()
        assertThat(restarted.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))
    }

    /** Insulin delivery and a very low BG must not go out of sight. */
    @Test
    fun `a dismissed urgent low keeps a quiet card, here and on the other phones`() {
        sut.raise(bgUrgentLow())

        sut.dismiss(BgAlert.SOURCE, "low")

        assertThat(card().sound).isNull()
        assertThat(alertPlatform.ringing).isEmpty()
        assertThat(sut.alarmScreen.value).isNull()

        val other = newAlerts()
        sut.resolve(BgAlert.SOURCE, "low")
        other.raise(bgUrgentLow())
        other.applySharedSilence(dismissedElsewhere(stage = urgentStage))
        assertThat(card().sound).isNull()
        assertThat(other.alarmScreen.value).isNull()
    }

    @Test
    fun `an alarm dismissed on another phone goes away here, with its alarm screen`() {
        sut.raise(bgLow())
        assertThat(sut.alarmScreen.value).isEqualTo(BgAlert.SOURCE to "low")

        sut.applySharedSilence(dismissedElsewhere())

        assertThat(cards()).isEmpty()
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(alertPlatform.ringing).isEmpty()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))
        // Not given on to the other phones a second time
        assertThat(storedShared).isEqualTo("[]")
        assertThat(link.sent).isEmpty()
    }

    /** Silenced here for longer, the quiet card goes, and it rings again only when this phone's own time is over. */
    @Test
    fun `an alarm silenced here goes away when another phone dismisses it, and keeps the longer time`() {
        sut.raise(bgLow())
        sut.silence(BgAlert.SOURCE, "low", 60)
        assertThat(card().sound).isNull()

        sut.applySharedSilence(dismissedElsewhere())

        assertThat(cards()).isEmpty()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(60))
    }

    /** The master sends every dismissal back in its doc, also the one this phone gave: that echo changes nothing. */
    @Test
    fun `the echo of this phone's own dismissal changes nothing`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")
        val snoozes = alertPlatform.snoozes.size

        sut.applySharedSilence(dismissedElsewhere())

        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))
        assertThat(alertPlatform.snoozes).hasSize(snoozes)
    }

    /** A kind that is silent on this phone: its card goes and comes back, and nothing rings, also not from a booking (iOS). */
    @Test
    fun `a silent kind dismissed on another phone comes back without a ring`() {
        sut.setChoice(BgAlert.LOW, AlertChoice.SILENT)
        sut.raise(bgLow())

        sut.applySharedSilence(dismissedElsewhere())
        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.snoozes).isEmpty()

        pass(30)

        assertThat(card().sound).isNull()
        assertThat(alertPlatform.screens).isEmpty()
        assertThat(alertPlatform.ringing).isEmpty()
    }

    /** The smart silence of the BG alarms makes a silence longer. That is not an answer: the card does not come back. */
    @Test
    fun `a dismissed alarm whose raiser makes the time longer stays away`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        sut.snooze(BgAlert.SOURCE, "low", 45)

        assertThat(cards()).isEmpty()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(45))
    }

    @Test
    fun `information that was dismissed does not come back`() {
        sut.raise(alert(severity = AlertSeverity.INFO))

        sut.dismiss("pump", "occlusion")
        assertThat(cards()).isEmpty()
        pass(31)

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.snoozes).isEmpty()
    }

    /** Answered on a notification left by a run that died, before the raiser raised it again: the other phones hear of it too. */
    @Test
    fun `a dismiss tapped before the alarm is raised again holds and reaches the other phones`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.dismiss(BgAlert.SOURCE, "low")
        assertThat(link.sent).isEmpty()

        sut.raise(bgLow())

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.screens).isEmpty()
        assertThat(link.sent.single().until).isEqualTo(minutesFromNow(30))
    }

    /** The alarm ended a moment before the tap. The next one is new, and the user has not seen it. */
    @Test
    fun `an answer to an alarm that just ended does not quiet the next one`() {
        sut.raise(bgLow())
        sut.resolve(BgAlert.SOURCE, "low")

        sut.dismiss(BgAlert.SOURCE, "low")
        sut.silence(BgAlert.SOURCE, "low", 15)
        sut.raise(bgLow(raisedAt = 900L))

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
    }

    // ---- an event: Dismiss ends it, Silence delays it -----------------------------------------------

    @Test
    fun `dismissing an event ends it and runs its answer once`() {
        var answers = 0
        sut.raise(alert(lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))

        sut.dismiss("pump", "occlusion")
        sut.dismiss("pump", "occlusion")

        assertThat(sut.active.value).isEmpty()
        assertThat(cards()).isEmpty()
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(answers).isEqualTo(1)
    }

    @Test
    fun `an event silenced for some minutes rings again after them`() {
        var answers = 0
        sut.raise(alert(lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))

        sut.silence("pump", "occlusion", 5)
        assertThat(card().sound).isNull()
        assertThat(sut.alarmScreen.value).isNull()
        pass(5)

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")
        assertThat(answers).isEqualTo(0)
    }

    /** The watch's quick snooze names no alarm: an event is answered, the others are quiet for their usual time. */
    @Test
    fun `silencing all answers the events, quiets the rest and opens no screen`() {
        var answers = 0
        sut.raise(alert(key = "bolus", lifetime = AlertLifetime.EVENT, onAnswered = { answers++ }))
        sut.raise(alert())
        sut.raise(alert(key = "battery", severity = AlertSeverity.WARNING))
        val screens = alertPlatform.screens.size

        sut.silenceAll()

        assertThat(sut.active.value.map { it.key }).containsExactly("occlusion", "battery")
        assertThat(answers).isEqualTo(1)
        assertThat(systemPlatform.soundingKey).isNull()
        assertThat(alertPlatform.screens).hasSize(screens)
        assertThat(sut.alarmScreen.value).isNull()
        // A warning does not ring on: it was not what the user silenced
        assertThat(alertPlatform.ringingKeys).containsExactly("battery")
    }

    // ---- one place at a time: what rings, and whose screen is up ------------------------------------

    @Test
    fun `the platform is told of every alert that waits for an answer, and of no other`() {
        sut.setChoice(TestKind("pump", AlertOrigin.PUMP, "quiet"), AlertChoice.SILENT)
        sut.raise(alert())
        sut.raise(alert(key = "battery", severity = AlertSeverity.WARNING))
        sut.raise(alert(key = "info", severity = AlertSeverity.INFO))
        sut.raise(alert(key = "quiet"))
        assertThat(alertPlatform.ringingKeys).containsExactly("occlusion", "battery")

        sut.silence("pump", "battery", 15)
        assertThat(alertPlatform.ringingKeys).containsExactly("occlusion")

        pass(15)
        assertThat(alertPlatform.ringingKeys).containsExactly("occlusion", "battery")

        sut.resolve("pump", "battery")
        sut.resolve("pump", "occlusion")
        assertThat(alertPlatform.ringing).isEmpty()
    }

    /** Only an alert that is no alarm on this phone may have a copy of its card in the tray, when the user wants that. */
    @Test
    fun `the card of an alert that rings, or was answered, has no copy in the system tray`() {
        sut.raise(alert())
        assertThat(card().alertCard!!.inSystemTray).isFalse()
        sut.silence("pump", "occlusion", 15)
        assertThat(card().alertCard!!.inSystemTray).isFalse()
        sut.pause(listOf(TestKind("pump", AlertOrigin.PUMP, "occlusion")), minutesFromNow(60))
        assertThat(card().alertCard!!.inSystemTray).isFalse()
        sut.resolveAll("pump")

        sut.setChoice(TestKind("pump", AlertOrigin.PUMP, "quiet"), AlertChoice.SILENT)
        sut.raise(alert(key = "quiet"))
        assertThat(card().alertCard!!.inSystemTray).isTrue()
        sut.resolveAll("pump")

        sut.raise(alert(key = "info", severity = AlertSeverity.INFO))
        assertThat(card().alertCard!!.inSystemTray).isTrue()
    }

    /** The user saw it in another place, so the list does not open by itself for it. Another important card opens it. */
    @Test
    fun `no card of an alert opens the list by itself`() {
        sut.raise(alert())
        assertThat(card().opensList).isFalse()

        notificationManager.post(NotificationId.PLUGIN_WORK_FAILED, "failed", sound = AlarmSound.ALARM)

        assertThat(notificationManager.notifications.value.filter { it.opensList }.map { it.id }).containsExactly(NotificationId.PLUGIN_WORK_FAILED)
    }

    @Test
    fun `Dismiss on the card dismisses the alarm on every phone`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(bgLow())

        card().alertCard!!.onDismiss()

        assertThat(cards()).isEmpty()
        assertThat(link.sent).hasSize(1)
    }

    @Test
    fun `a tap on the card opens the alarm screen, also of a warning, until it is answered`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))
        assertThat(sut.alarmScreen.value).isNull()

        card().alertCard!!.onOpen!!()
        assertThat(alertPlatform.screens).containsExactly("occlusion")
        assertThat(alertPlatform.screenVibrations).containsExactly(false)
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")

        sut.silence("pump", "occlusion", 15)
        assertThat(sut.alarmScreen.value).isNull()

        // Quiet, it can still be opened, and the raiser's longer silence does not close it
        card().alertCard!!.onOpen!!()
        sut.snooze("pump", "occlusion", 45)
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")
        sut.dismiss("pump", "occlusion")
        assertThat(sut.alarmScreen.value).isNull()
    }

    @Test
    fun `information has nothing to open`() {
        sut.raise(alert(severity = AlertSeverity.INFO))

        assertThat(card().alertCard!!.onOpen).isNull()
    }

    @Test
    fun `a screen opened from the notification is known, and refused for an alert that is over`() {
        sut.raise(alert(severity = AlertSeverity.WARNING))

        assertThat(sut.screenOpened("pump", "occlusion")).isTrue()
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")

        sut.resolve("pump", "occlusion")
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(sut.screenOpened("pump", "occlusion")).isFalse()
        assertThat(sut.alarmScreen.value).isNull()
    }

    /** The screen shows what came of the action: it closes when the alert ends or is answered, not when the action fails. */
    @Test
    fun `the alarm screen stays open while the action runs and after it failed`() {
        sut.raise(alert(action = AlertAction(TextRef.Literal("Clear")) { false }))

        sut.act("pump", "occlusion")
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")
        scope.runCurrent()
        assertThat(sut.alarmScreen.value).isEqualTo("pump" to "occlusion")

        sut.silence("pump", "occlusion", 15)
        assertThat(sut.alarmScreen.value).isNull()
    }

    /** Only the start of an alarm vibrates, and not one that vibrates by itself. */
    @Test
    fun `the phone vibrates with the screen of a new alarm only`() {
        sut.raise(alert())
        sut.raise(alert(key = "empty"))
        sut.silence("pump", "empty", 15)
        assertThat(alertPlatform.screens).containsExactly("occlusion", "empty", "occlusion").inOrder()
        assertThat(alertPlatform.screenVibrations).containsExactly(true, true, false).inOrder()

        sut.setChoice(TestKind("pump", AlertOrigin.PUMP, "buzz"), AlertChoice.VIBRATE)
        sut.raise(alert(key = "buzz"))
        assertThat(alertPlatform.screenVibrations.last()).isFalse()
    }

    @Test
    fun `the buttons of an alert follow its lifetime, its source and its severity`() {
        fun warning(a: Alert) = Alert(kind = a.kind, key = a.key, severity = AlertSeverity.WARNING, title = a.title, raisedAt = a.raisedAt, lifetime = a.lifetime)

        assertThat(bgLow().answers).isEqualTo(AlertAnswers(dismiss = true, silenceMinutes = listOf(15)))
        assertThat(warning(bgLow()).answers).isEqualTo(AlertAnswers(dismiss = true, silenceMinutes = listOf(15, 30)))
        assertThat(alert().answers).isEqualTo(AlertAnswers(dismiss = false, silenceMinutes = listOf(15, 30)))
        assertThat(warning(alert()).answers).isEqualTo(AlertAnswers(dismiss = false, silenceMinutes = listOf(5, 15, 30)))
        assertThat(alert(lifetime = AlertLifetime.EVENT).answers).isEqualTo(AlertAnswers(dismiss = true, silenceMinutes = listOf(5)))
    }

    @Test
    fun `a dismissal from a phone whose clock is far ahead is refused`() {
        sut.raise(bgLow())

        sut.applySharedSilence(dismissedElsewhere(sentAt = now + 10 * 60_000L))

        assertThat(card().sound).isEqualTo(AlarmSound.ALARM)
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(0L)
    }

    /** The readings may come to this phone a moment later: the dismissal waits for the alarm it is for. */
    @Test
    fun `a dismissal of an alarm not raised here yet holds when it is raised`() {
        sut.applySharedSilence(dismissedElsewhere())

        sut.raise(bgLow())

        assertThat(cards()).isEmpty()
        assertThat(alertPlatform.screens).isEmpty()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))
    }

    @Test
    fun `a waiting dismissal does not quiet a later occurrence`() {
        sut.applySharedSilence(dismissedElsewhere())

        sut.raise(bgLow(raisedAt = minutesFromNow(10)))

        assertThat(alertPlatform.screens).containsExactly("low")
    }

    /** The other phone had no network for a while. This one rang on all the time. */
    @Test
    fun `a dismissal that comes late ends the alarm that rings since then`() {
        sut.raise(bgLow())
        pass(20)
        assertRings()

        sut.applySharedSilence(dismissedElsewhere(minutes = 10, sentAt = minutesFromNow(-20)))

        assertDismissed()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(10))
    }

    @Test
    fun `urgent low is dismissed from another phone only briefly`() {
        sut.raise(bgUrgentLow())

        sut.applySharedSilence(dismissedElsewhere(minutes = 120, stage = urgentStage))

        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(now + Alerts.PROTECTED_SILENCE_MAX_MINUTES * 60_000L)
    }

    @Test
    fun `the master's list keeps one silence per alarm and drops the ones that are over`() {
        val first = SharedSilence(BgAlert.SOURCE, "low", until = now + 60_000L, sentAt = now)
        val over = SharedSilence(BgAlert.SOURCE, "high", until = now - 1L, sentAt = now)
        val second = first.copy(until = now + 120_000L)

        assertThat(SharedSilence.merge(listOf(first, over), second, now)).containsExactly(second)
    }

    // ---- one BG alarm that gets better and worse (decided 2026-12-17) -------------------------------

    @Test
    fun `a new reading and another name of the same alarm do not ring again`() {
        sut.raise(bgLow(text = "3.8"))

        sut.raise(bgLow(raisedAt = 900L, text = "3.7"))

        assertRings()
        assertThat(card().text).isEqualTo("text")
        assertThat(sut.active.value.single().raisedAt).isEqualTo(900L)
        assertThat(alertPlatform.screens).containsExactly("low")
    }

    @Test
    fun `an alarm that gets worse rings through a Dismiss and through a Silence`() {
        val answers = listOf({ sut.dismiss(BgAlert.SOURCE, "low") }, { sut.silence(BgAlert.SOURCE, "low", 60) })
        answers.forEach { answer ->
            storedSilences = "[]"
            setUp()
            alertPlatform.screens.clear()
            sut.raise(bgLow())
            answer()
            assertThat(sut.alarmScreen.value).isNull()

            sut.raise(bgUrgentLow())

            assertRings()
            assertThat(alertPlatform.screens).containsExactly("low", "low")
            // Nothing of the old answer is left for a restart
            assertThat(storedSilences).isEqualTo("[]")
        }
    }

    @Test
    fun `a dismissed low does not quiet a high`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        sut.raise(bgHigh())

        assertRings()
    }

    @Test
    fun `a dismissed alarm that gets better, and as bad as it was, stays away`() {
        sut.raise(bgUrgentLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        sut.raise(bgLow())
        sut.raise(bgUrgentLow())

        assertThat(card().sound).isNull()
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(15))
    }

    /** A high that comes down fast is one alarm with one Dismiss. But a second fall is news, though the high was there all the time. */
    @Test
    fun `a Dismiss holds for the high when the fall is over, and not for the next fall`() {
        sut.raise(bg(BgAlert.FALLING_FAST, fallingFromHighStage))
        sut.dismiss(BgAlert.SOURCE, "low")

        sut.raise(bgHigh())
        assertDismissed()

        sut.raise(bg(BgAlert.FALLING_FAST, fallingFromHighStage))
        assertRings()
    }

    @Test
    fun `what is over is forgotten also by the stored answer`() {
        sut.raise(bg(BgAlert.FALLING_FAST, fallingFromHighStage))
        sut.dismiss(BgAlert.SOURCE, "low")
        sut.raise(bgHigh())

        sut = newAlerts()
        sut.raise(bg(BgAlert.FALLING_FAST, fallingFromHighStage))

        assertRings()
    }

    /** A warning sounds once. With no answer to it, each time it gets worse is told, as before there was one BG alarm. */
    @Test
    fun `a warning sounds each time it gets worse`() {
        val below70 = AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(6000, 930))
        val below65 = AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(6000, 935))

        sut.raise(bg(BgAlert.LOW, below70, text = "68"))
        sut.raise(bg(BgAlert.LOW, below65, text = "64"))
        assertThat(alertPlatform.chimes).hasSize(2)
        sut.raise(bg(BgAlert.LOW, below70, text = "69"))
        assertThat(alertPlatform.chimes).hasSize(2)
        sut.raise(bg(BgAlert.LOW, below65, text = "63"))
        assertThat(alertPlatform.chimes).hasSize(3)
    }

    /** The answer on the other phone was for a low. Here it is an urgent low, which nobody has seen. */
    @Test
    fun `a Dismiss of another phone does not quiet a worse alarm here`() {
        sut.raise(bgUrgentLow())

        sut.applySharedSilence(dismissedElsewhere())

        assertRings()
    }

    private val fallingStage = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(4150, 0))
    private val predictedLowStage = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(5930, 0))
    private val risingStage = AlertStage(AlertSeverity.CRITICAL, high = AlertStage.Depth(1150, 0))

    /** Falling fast dismissed on a client, while the master has the prediction already: the master rang on (2026-12-31). */
    @Test
    fun `a Dismiss of falling fast on another phone quiets the predicted low here, also at the next reading`() {
        sut.raise(bg(BgAlert.PREDICTED_LOW, predictedLowStage))
        assertRings()

        sut.applySharedSilence(dismissedElsewhere(stage = fallingStage))
        assertDismissed()

        sut.raise(bg(BgAlert.PREDICTED_LOW, predictedLowStage, text = "the next reading"))
        assertDismissed()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))

        // A low that is there now is news
        sut.raise(bgLow())
        assertRings()
    }

    @Test
    fun `a waiting Dismiss of falling fast holds for a predicted low, also at the next reading`() {
        sut.applySharedSilence(dismissedElsewhere(stage = fallingStage))

        sut.raise(bg(BgAlert.PREDICTED_LOW, predictedLowStage))
        sut.raise(bg(BgAlert.PREDICTED_LOW, predictedLowStage, text = "the next reading"))

        assertDismissed()
    }

    /** On this phone the user sees the predicted low come after the fall: it is worse, and rings. */
    @Test
    fun `falling fast dismissed on this phone does not quiet a predicted low that comes later`() {
        sut.raise(bg(BgAlert.FALLING_FAST, fallingStage))
        sut.dismiss(BgAlert.SOURCE, "low")
        assertDismissed()

        sut.raise(bg(BgAlert.PREDICTED_LOW, predictedLowStage))

        assertRings()
    }

    /** High is Off on this client. Its Dismiss of rising fast goes to the master with the high, and this phone keeps its own. */
    @Test
    fun `a Dismiss tells the other phones also what makes no sound here`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(
            Alert(
                kind = BgAlert.RISING_FAST, key = "low", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("Rising fast"), raisedAt = 500L,
                stage = risingStage, sharedStage = highStage
            )
        )

        sut.dismiss(BgAlert.SOURCE, "low")

        assertThat(link.sent.single().stage).isEqualTo(highStage)
        assertDismissed()
        // Answered here was the rise
        sut.raise(bgHigh())
        assertRings()
    }

    @Test
    fun `a Dismiss of a worse alarm on another phone holds here, and also when it gets as bad`() {
        sut.raise(bgLow())

        sut.applySharedSilence(dismissedElsewhere(minutes = 60, stage = urgentStage))
        assertDismissed()

        sut.raise(bgUrgentLow())
        // A very low BG must not go out of sight, and is never quiet for long
        assertThat(card().sound).isNull()
        assertThat(sut.alarmScreen.value).isNull()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(now + Alerts.PROTECTED_SILENCE_MAX_MINUTES * 60_000L)
    }

    /** The master sends its list with every status document. */
    @Test
    fun `a Dismiss of another phone is used once`() {
        val dismissal = dismissedElsewhere()
        sut.raise(bgLow())
        sut.applySharedSilence(dismissal)
        sut.raise(bgUrgentLow())
        assertRings()

        // Better again, but the urgent low was not answered
        sut.raise(bgLow())
        sut.applySharedSilence(dismissal)

        assertRings()
    }

    @Test
    fun `the echo of this phone's own Dismiss is not used again`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")
        sut.raise(bgUrgentLow())
        sut.raise(bgLow())

        sut.applySharedSilence(link.sent.single())

        assertRings()
    }

    /** With the long time of the one and the urgent low of the other, an urgent low would be quiet for an hour. */
    @Test
    fun `of two answers that do not cover each other the newer one holds`() {
        sut.raise(bgLow())
        sut.silence(BgAlert.SOURCE, "low", 60)

        sut.applySharedSilence(dismissedElsewhere(minutes = 15, stage = urgentStage))

        assertDismissed()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(15))
    }

    @Test
    fun `after a restart an answer holds for what is not worse`() {
        sut.raise(bgLow())
        sut.dismiss(BgAlert.SOURCE, "low")

        // Named by another rule now, which matched a little later
        sut = newAlerts()
        sut.raise(bgLow(raisedAt = minutesFromNow(5)))
        assertThat(cards()).isEmpty()
        assertThat(sut.silencedUntil(BgAlert.SOURCE, "low")).isEqualTo(minutesFromNow(30))

        sut = newAlerts()
        sut.raise(bgUrgentLow())
        assertRings()
    }

    /** Smart silence makes a silence longer while BG comes back. When it does not, the alarm must ring as ever. */
    @Test
    fun `an alarm whose silence was made longer rings when it gets worse`() {
        sut.raise(bgLow())
        sut.silence(BgAlert.SOURCE, "low", 15)
        sut.snooze(BgAlert.SOURCE, "low", 25)

        sut.raise(bgUrgentLow())

        assertRings()
    }

    /** One alarm for kinds with different choices: the card follows the kind that names it now. */
    @Test
    fun `a card comes back when the alarm gets a kind that is not off`() {
        sut.raise(bgLow())
        sut.setChoice(BgAlert.LOW, AlertChoice.OFF)
        assertThat(cards()).isEmpty()

        sut.setChoice(BgAlert.HIGH, AlertChoice.SILENT)
        sut.raise(bgHigh())

        assertThat(card().sound).isNull()
    }

    @Test
    fun `an alarm that got worse while its kind was paused rings when the pause ends`() {
        sut.raise(bgLow())
        sut.pause(listOf(BgAlert.LOW, BgAlert.HIGH), minutesFromNow(60))
        sut.raise(bgHigh())
        assertThat(card().sound).isNull()

        sut.resume(listOf(BgAlert.LOW, BgAlert.HIGH))

        assertRings()
    }

    /** The screen of an older alarm can come back when the user opens AAPS, after they opened and left another one's. */
    @Test
    fun `the core knows which alarm is on the screen`() {
        sut.raise(bgLow())
        sut.raise(alert(severity = AlertSeverity.WARNING))
        sut.screenOpened("pump", "occlusion")

        sut.screenShown(BgAlert.SOURCE, "low")
        assertThat(sut.alarmScreen.value).isEqualTo(BgAlert.SOURCE to "low")

        sut.dismiss(BgAlert.SOURCE, "low")
        val before = sut.alarmScreen.value
        // Answered: a late start of its screen does not make it the one on the screen
        sut.screenShown(BgAlert.SOURCE, "low")
        sut.screenShown(BgAlert.SOURCE, "not there")
        assertThat(sut.alarmScreen.value).isEqualTo(before)
    }
}