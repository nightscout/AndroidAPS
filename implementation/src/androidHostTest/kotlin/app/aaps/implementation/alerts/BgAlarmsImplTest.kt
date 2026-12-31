package app.aaps.implementation.alerts

import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.AlertSound
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.AlertStage
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlarmRule
import app.aaps.core.interfaces.alerts.BgAlarmRules
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.BgDirection
import app.aaps.core.interfaces.alerts.BgRuleType
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** The urgent low BG alarm (`_docs/ALARMS.md`, step 2a): when it rings, when it ends, and what it carries. */
class BgAlarmsImplTest : TestBase() {

    /** What the evaluator asks of the alert core. */
    private class RecordingAlerts : Alerts {

        private val _active = MutableStateFlow<List<Alert>>(emptyList())
        override val active: StateFlow<List<Alert>> = _active
        override val sounding: Alert? = null
        override val choices = MutableStateFlow<Map<String, AlertChoice>>(emptyMap())
        val raised = mutableListOf<Alert>()
        val resolved = mutableListOf<String>()

        override fun setChoice(setting: AlertSetting, choice: AlertChoice) {}
        override fun clearChoice(kind: AlertKind) {}
        override fun raise(alert: Alert) {
            raised += alert
            _active.value = _active.value.filterNot { it.source == alert.source && it.key == alert.key } + alert
        }

        override fun resolve(source: String, key: String) {
            resolved += key
            _active.value = _active.value.filterNot { it.source == source && it.key == key }
        }

        override fun resolveAll(source: String) {}
        override fun silence(source: String, key: String, minutes: Int?) {}

        /** Until when each key is silenced, as the test sets it. */
        val silenced = mutableMapOf<String, Long>()
        val snoozed = mutableListOf<Pair<String, Int>>()
        override fun snooze(source: String, key: String, minutes: Int) {
            snoozed += key to minutes
        }

        override val pauses = MutableStateFlow<Map<String, Long>>(emptyMap())
        override fun pause(kinds: Collection<AlertKind>, until: Long) {}
        override fun resume(kinds: Collection<AlertKind>) {}
        override val sounds: StateFlow<Map<String, AlertSound>> = MutableStateFlow(emptyMap())
        override fun setSound(setting: AlertSetting, sound: AlertSound?) {}
        override fun test(kind: AlertKind, severity: AlertSeverity, vibrate: Boolean): Boolean = true
        override fun dismiss(source: String, key: String) {}
        override fun silenceAll() {}
        override fun applySharedSilence(silence: SharedSilence) {}
        override fun silencedUntil(source: String, key: String): Long = silenced[key] ?: 0L
        override fun act(source: String, key: String) {}
        val booked = mutableListOf<Pair<Alert, Long>>()
        override fun schedule(alert: Alert, at: Long): Boolean {
            booked += alert to at
            return true
        }

        override fun unschedule(source: String, key: String) {}
    }

    private val persistenceLayer: PersistenceLayer = mock()
    private val preferences: Preferences = mock()
    private val profileUtil: ProfileUtil = mock()
    private val notificationManager: NotificationManager = mock()
    private val rh: TextResolver = mock()
    private val dateUtil: DateUtil = mock()
    private val config: Config = mock()
    private val loop: Loop = mock()
    private val processedDeviceStatusData: ProcessedDeviceStatusData = mock()
    private val iobCobCalculator: IobCobCalculator = mock()
    private val autosensDataStore: AutosensDataStore = mock()
    private val activePlugin: ActivePlugin = mock()
    private val ownSensor: CgmDriver = mock()
    private val otherApp: BgSource = mock()
    private val alerts = RecordingAlerts()
    private val ruleList = MutableStateFlow<List<BgAlarmRule>>(emptyList())
    private val rules = object : BgAlarmRules {
        override val rules: StateFlow<List<BgAlarmRule>> = ruleList
        override fun save(rules: List<BgAlarmRule>) {}
    }

    private val now = 1_000_000_000L
    private val minute = 60_000L
    private var readings = listOf<GV>()

    private lateinit var sut: BgAlarmsImpl

    @BeforeEach
    fun setUp() {
        whenever(dateUtil.now()).thenReturn(now)
        whenever(preferences.get(UnitDoubleKey.AlertUrgentLow)).thenReturn(54.0)
        doAnswer { it.arguments[0] as Double }.whenever(profileUtil).convertToMgdlDetect(any())
        doAnswer { "${(it.arguments[0] as Double).toInt()} mg/dl" }.whenever(profileUtil).fromMgdlToStringWithUnits(anyOrNull())
        // A text shows as its name with its arguments
        doAnswer { shown(it.arguments[0] as TextRef) }.whenever(rh).gs(any<TextRef>())
        runBlocking { whenever(persistenceLayer.getBgReadingsDataFromTime(any(), eq(false))).thenAnswer { readings } }
        whenever(iobCobCalculator.ads).thenReturn(autosensDataStore)
        // AAPS reads the sensor itself: only then there is an urgent low
        whenever(activePlugin.activeBgSource).thenReturn(ownSensor)
        sut = BgAlarmsImpl(
            persistenceLayer, preferences, rules, UrgentLowAvailability(activePlugin, preferences, config, mock<RxBus>()), alerts, profileUtil, mock<DecimalFormatter>(),
            notificationManager, rh, dateUtil, config, loop, processedDeviceStatusData, iobCobCalculator, mock<RxBus>(), aapsLogger, mock<CoroutineScope>()
        )
    }

    /** Readings every 5 minutes, the newest [values] last, the newest one now. */
    private fun readings(vararg values: Double, newestAt: Long = now) {
        readings = values.reversed().mapIndexed { i, v -> gv(newestAt - i * 5 * minute, v) }
    }

    private fun gv(at: Long, value: Double) = GV(
        timestamp = at, value = value, raw = null, noise = null, trendArrow = TrendArrow.FLAT, sourceSensor = SourceSensor.UNKNOWN
    )

    private fun evaluate() = runBlocking { sut.evaluate() }

    private fun shown(text: TextRef): String = when (text) {
        is TextRef.Named -> if (text.args.isEmpty()) text.name else "${text.name}(${text.args.joinToString()})"
        else             -> text.toString()
    }

    /** The one BG alarm that is on now. */
    private fun alarm(): Alert = alerts.active.value.single { it.kind != BgAlert.STALE }

    @Test
    fun `a reading below the threshold rings urgent low`() {
        readings(70.0, 60.0, 50.0)

        evaluate()

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(BgAlert.URGENT_LOW)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        // Rings also in Do Not Disturb, and is silenced only briefly
        assertThat(alert.breakThroughDnd).isTrue()
        assertThat(alert.silenceMinutes).isEqualTo(15)
    }

    @Test
    fun `nothing rings above the threshold`() {
        readings(70.0, 60.0, 55.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** The occurrence is the episode: the same episode is the same alert after a restart, so its silence holds. */
    @Test
    fun `the alert's time is the first reading of the low episode`() {
        readings(80.0, 57.0, 52.0, 50.0)

        evaluate()

        // 57 is within the end margin, so the episode started there, 10 minutes ago
        assertThat(alerts.raised.single().raisedAt).isEqualTo(now - 10 * minute)
    }

    @Test
    fun `it ends only a little above the threshold`() {
        readings(50.0)
        evaluate()

        readings(50.0, 57.0)
        evaluate()
        assertThat(alerts.resolved).isEmpty()

        readings(50.0, 57.0, 60.0)
        evaluate()
        assertThat(alerts.resolved).containsExactly(BgAlarmsImpl.KEY_GLUCOSE)
    }

    /** Old data is the stale data alarm's job; a level alarm neither starts nor ends on it. */
    @Test
    fun `old readings change nothing`() {
        readings(50.0, newestAt = now - 20 * minute)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** `_docs/CGM_DESIGN.md`, section 3: a reading from the future neither raises nor ends an alarm. */
    @Test
    fun `a reading from the future is not used`() {
        readings = listOf(gv(now + 10 * minute, 40.0), gv(now, 80.0))

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    // ---- the user's own rules (step 2a-2) ----------------------------------------------------------

    private fun low(threshold: Double, id: String = "low$threshold", severity: AlertSeverity = AlertSeverity.WARNING) =
        BgAlarmRule(id = id, direction = BgDirection.LOW, thresholdMgdl = threshold, severity = severity)

    private fun high(threshold: Double, duration: Int = 0) =
        BgAlarmRule(id = "high$threshold", direction = BgDirection.HIGH, thresholdMgdl = threshold, durationMinutes = duration)

    /** The silence where the user does not pick one is the kind's (decided 2026-11-26), not a setting of the rule. */
    @Test
    fun `a low rule rings as the low kind with its own severity and the kind's silence`() {
        ruleList.value = listOf(low(70.0))
        readings(80.0, 75.0, 68.0)

        evaluate()

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(BgAlert.LOW)
        assertThat(alert.key).isEqualTo(BgAlarmsImpl.KEY_GLUCOSE)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.silenceMinutes).isEqualTo(30)
        assertThat(alert.breakThroughDnd).isFalse()
    }

    @Test
    fun `a high rule rings as the high kind`() {
        ruleList.value = listOf(high(250.0))
        readings(240.0, 255.0)

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.HIGH)
        assertThat(alerts.raised.single().key).isEqualTo(BgAlarmsImpl.KEY_GLUCOSE)
        // A high can wait longer than a low
        assertThat(alerts.raised.single().silenceMinutes).isEqualTo(60)
    }

    /**
     * A level rule rings at the first reading past its threshold, also one that came with a delay from somewhere
     * (decided 2026-11-27): a false low ends by itself, "only if it stays high" is persistent high.
     */
    @Test
    fun `a level rule rings at the first reading past its threshold whatever delay it has`() {
        ruleList.value = listOf(high(250.0, duration = 15), low(80.0).copy(durationMinutes = 15))
        readings(200.0, 255.0)
        evaluate()
        assertThat(alerts.raised.single().raisedAt).isEqualTo(now)

        alerts.raised.clear()
        readings(100.0, 75.0)
        evaluate()
        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.LOW)
    }

    @Test
    fun `a disabled rule or one outside its window does not ring`() {
        val from = 600
        ruleList.value = listOf(low(70.0).copy(enabled = false), low(75.0, id = "empty").copy(fromMinute = from, toMinute = from))
        readings(60.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    @Test
    fun `a window may cross midnight`() {
        val night = low(70.0).copy(fromMinute = 22 * 60, toMinute = 7 * 60)

        assertThat(night.appliesAt(23 * 60)).isTrue()
        assertThat(night.appliesAt(3 * 60)).isTrue()
        assertThat(night.appliesAt(12 * 60)).isFalse()
    }

    /** Urgent low is the strongest low: it replaces the low rule at once, and rings. */
    @Test
    fun `urgent low takes over from a low rule`() {
        ruleList.value = listOf(low(70.0))
        readings(68.0, newestAt = now - 10 * minute)
        evaluate()

        readings(68.0, 60.0, 50.0)
        evaluate()

        assertThat(alerts.raised.last().kind).isEqualTo(BgAlert.URGENT_LOW)
        assertThat(alerts.raised.last().raisedAt).isNotEqualTo(alerts.raised.first().raisedAt)
    }

    /** Coming back from urgent low into the low range is the same occurrence: it does not ring again. */
    @Test
    fun `a weaker rule taking over keeps the occurrence`() {
        ruleList.value = listOf(low(70.0))
        readings(50.0)
        evaluate()
        val urgentAt = alerts.raised.single().raisedAt

        readings(50.0, 62.0, 65.0)
        evaluate()

        assertThat(alerts.raised.last().kind).isEqualTo(BgAlert.LOW)
        assertThat(alerts.raised.last().raisedAt).isEqualTo(urgentAt)
    }

    // ---- urgent low exists only while AAPS reads the sensor itself ------------------------------------

    private fun readingsFromAnotherApp() {
        whenever(activePlugin.activeBgSource).thenReturn(otherApp)
    }

    /** The other app can ring for the same low, and the user had to stop two alarms. */
    @Test
    fun `there is no urgent low with the readings of another app`() {
        readingsFromAnotherApp()
        readings(70.0, 60.0, 50.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** Urgent low replaces the user's low rule. Without urgent low the rule must ring also below that threshold. */
    @Test
    fun `the user's low rule rings also below the urgent low threshold with the readings of another app`() {
        readingsFromAnotherApp()
        ruleList.value = listOf(low(70.0))
        readings(80.0, 50.0)

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.LOW)
        assertThat(alerts.raised.single().breakThroughDnd).isFalse()
    }

    @Test
    fun `a change to another app ends urgent low`() {
        readings(50.0)
        evaluate()

        readingsFromAnotherApp()
        evaluate()

        assertThat(alerts.resolved).containsExactly(BgAlarmsImpl.KEY_GLUCOSE)
        assertThat(alerts.active.value).isEmpty()
    }

    /** Old readings end no alarm. Urgent low would ring on until the first reading of the new source. */
    @Test
    fun `a change to another app ends urgent low also when the readings are old`() {
        readings(50.0)
        evaluate()

        readingsFromAnotherApp()
        readings(50.0, newestAt = now - 20 * minute)
        evaluate()

        assertThat(alerts.resolved).containsExactly(BgAlarmsImpl.KEY_GLUCOSE)
    }

    @Test
    fun `old readings do not end urgent low while AAPS reads the sensor itself`() {
        readings(50.0)
        evaluate()

        readings(50.0, newestAt = now - 20 * minute)
        evaluate()

        assertThat(alerts.resolved).isEmpty()
        assertThat(alerts.active.value.single().kind).isEqualTo(BgAlert.URGENT_LOW)
    }

    /** Old readings with a change of the source end only urgent low: a low of the user's own rule stays, as before. */
    @Test
    fun `a change to another app does not end the user's low when the readings are old`() {
        ruleList.value = listOf(low(70.0))
        readings(65.0)
        evaluate()

        readingsFromAnotherApp()
        readings(65.0, newestAt = now - 20 * minute)
        evaluate()

        assertThat(alerts.resolved).isEmpty()
    }

    /** The source of a client is always Nightscout, so the client does what its master does. */
    @Test
    fun `a client has urgent low when its master reads the sensor itself`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        readingsFromAnotherApp()
        readings(50.0)
        evaluate()
        assertThat(alerts.raised).isEmpty()

        whenever(preferences.get(BooleanNonKey.MasterReadsSensor)).thenReturn(true)
        evaluate()
        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.URGENT_LOW)
    }

    /** The card after the update must not tell about an alarm that is not there. */
    @Test
    fun `the intro card tells about urgent low only when AAPS reads the sensor itself`() {
        whenever(rh.gs(InterfacesStrings.bg_alarms_intro)).thenReturn("intro")
        whenever(rh.gs(InterfacesStrings.bg_alarms_intro_own_sensor)).thenReturn("intro with urgent low")

        sut.showIntroOnce()
        readingsFromAnotherApp()
        sut.showIntroOnce()

        // The text is the second argument of each card
        val texts = mockingDetails(notificationManager).invocations.map { it.arguments[1] }
        assertThat(texts).containsExactly("intro with urgent low", "intro").inOrder()
    }

    /** An edited threshold applies at once: the alert of the rule as it was must not stay (found on the Pixel). */
    @Test
    fun `an edited rule ends its alert when the readings are clear of the new threshold`() {
        ruleList.value = listOf(low(90.0, id = "r"))
        readings(79.0)
        evaluate()
        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.LOW)

        ruleList.value = listOf(low(72.0, id = "r"))
        evaluate()

        assertThat(alerts.resolved).containsExactly(BgAlarmsImpl.KEY_GLUCOSE)
    }

    // ---- stale data (step 2b) -----------------------------------------------------------------------

    private fun staleOn(thresholdMinutes: Int = 30) {
        whenever(preferences.get(IntKey.AlertsStaleDataThreshold)).thenReturn(thresholdMinutes)
        whenever(dateUtil.timeString(any())).thenReturn("14:35")
    }

    /** Booked whatever this phone chose: its kind is Off by default, and then the core shows nothing and books nothing on the phone. */
    @Test
    fun `the stale data alarm is booked at the last reading plus the threshold`() {
        staleOn()
        readings(100.0)

        evaluate()

        val (alert, at) = alerts.booked.single()
        assertThat(alert.kind).isEqualTo(BgAlert.STALE)
        assertThat(at).isEqualTo(now + 30 * minute)
        // The same gap is the same alert, so a silence of it holds
        assertThat(alert.raisedAt).isEqualTo(at)
    }

    @Test
    fun `the same booking is not made again`() {
        staleOn()
        readings(100.0)

        evaluate()
        evaluate()

        assertThat(alerts.booked).hasSize(1)
    }

    /**
     * #5495: after a cold start the newest stored reading is old only because the app was not running. That must not
     * ring at once: the alarm waits a grace time for the first reading.
     */
    @Test
    fun `after a start the stale data alarm waits for the first reading`() {
        staleOn()
        sut.startedAt = now
        readings(100.0, newestAt = now - 45 * minute)

        evaluate()

        assertThat(alerts.booked.single().second).isEqualTo(now + BgAlarmsImpl.STALE_GRACE_MS)
    }

    @Test
    fun `a reading in time ends the stale data alarm and books the next one`() {
        staleOn()
        alerts.raise(Alert(kind = BgAlert.STALE, key = BgAlarmsImpl.KEY_STALE, severity = AlertSeverity.CRITICAL, title = BgAlert.STALE.title, raisedAt = now - minute))
        readings(100.0)

        evaluate()

        assertThat(alerts.resolved).contains(BgAlarmsImpl.KEY_STALE)
        assertThat(alerts.booked.single().second).isEqualTo(now + 30 * minute)
    }

    // ---- persistent high, rate and predicted low (step 2c) -------------------------------------------

    private fun persistentHigh(threshold: Double, duration: Int) =
        BgAlarmRule(id = "ph$threshold", type = BgRuleType.PERSISTENT_HIGH, direction = BgDirection.HIGH, thresholdMgdl = threshold, durationMinutes = duration)

    private fun rate(direction: BgDirection, perMinute: Double) =
        BgAlarmRule(id = "rate$direction$perMinute", type = BgRuleType.RATE, direction = direction, thresholdMgdl = perMinute)

    private fun predictedLow(threshold: Double, aheadMinutes: Int = 30) =
        BgAlarmRule(id = "pl$threshold", type = BgRuleType.PREDICTED_LOW, direction = BgDirection.LOW, thresholdMgdl = threshold, durationMinutes = aheadMinutes)

    /** Readings every [stepMinutes], the newest now: [first], then [perStep] more each step, [count] readings. */
    private fun line(first: Double, perStep: Double, count: Int, stepMinutes: Int = 5) {
        readings = (0 until count).map { i -> gv(now - (count - 1 - i) * stepMinutes * minute, first + i * perStep) }.reversed()
    }

    @Test
    fun `persistent high rings after its time with regular readings`() {
        ruleList.value = listOf(persistentHigh(180.0, duration = 30))
        readings(170.0, 200.0, 200.0, 200.0, 200.0, 200.0, 200.0, 200.0)

        evaluate()

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(BgAlert.PERSISTENT_HIGH)
        assertThat(alert.raisedAt).isEqualTo(now - 30 * minute)
    }

    @Test
    fun `persistent high does not ring while BG comes down`() {
        ruleList.value = listOf(persistentHigh(180.0, duration = 30))
        line(first = 260.0, perStep = -5.0, count = 8)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    @Test
    fun `persistent high does not ring with a gap in the readings`() {
        ruleList.value = listOf(persistentHigh(180.0, duration = 30))
        readings = listOf(0, 5, 10, 22, 27, 30).map { gv(now - it * minute, 200.0) }

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    @Test
    fun `falling fast rings when the average and the last step are both past the rate`() {
        ruleList.value = listOf(rate(BgDirection.LOW, 1.5))
        line(first = 150.0, perStep = -10.0, count = 7)

        evaluate()

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(BgAlert.FALLING_FAST)
    }

    @Test
    fun `falling fast works the same with 1-minute readings`() {
        ruleList.value = listOf(rate(BgDirection.LOW, 1.5))
        line(first = 150.0, perStep = -2.0, count = 31, stepMinutes = 1)

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.FALLING_FAST)
    }

    /** A fall that has stopped does not ring, though the average over 15 minutes is still steep. */
    @Test
    fun `falling fast does not ring when the last step is flat`() {
        ruleList.value = listOf(rate(BgDirection.LOW, 1.5))
        readings(150.0, 140.0, 130.0, 120.0, 110.0, 100.0, 100.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** One noisy jump is not a rise: the average over 15 minutes stays small. */
    @Test
    fun `one jump does not ring rising fast`() {
        ruleList.value = listOf(rate(BgDirection.HIGH, 2.0))
        readings(120.0, 120.0, 121.0, 120.0, 121.0, 120.0, 135.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    @Test
    fun `the rate is per minute, the line through the readings`() {
        line(first = 100.0, perStep = 10.0, count = 4)

        val points = readings.map { BgAlarmsImpl.Reading(it.timestamp, it.value) }
        assertThat(BgAlarmsImpl.averageRate(points, BgAlarmsImpl.RATE_WINDOW_MS, 10 * minute)).isWithin(0.001).of(2.0)
        // Too short a span makes no rate
        assertThat(BgAlarmsImpl.averageRate(points.take(2), BgAlarmsImpl.RATE_WINDOW_MS, 10 * minute)).isNull()
    }

    private fun prediction(vararg values: Double, at: Long = now, sensor: SourceSensor = SourceSensor.IOB_PREDICTION): APSResult {
        val result: APSResult = mock()
        whenever(result.date).thenReturn(at)
        whenever(result.predictionsAsGv).thenReturn(
            values.mapIndexed { i, v -> GV(timestamp = at + i * 5 * minute, value = v, raw = null, noise = null, trendArrow = TrendArrow.NONE, sourceSensor = sensor) }.toMutableList()
        )
        return result
    }

    private fun masterPrediction(result: APSResult) {
        whenever(config.APS).thenReturn(true)
        whenever(loop.lastRun).thenReturn(Loop.LastRun().apply { constraintsProcessed = result })
    }

    @Test
    fun `predicted low rings when the loop predicts a low within the time ahead`() {
        whenever(dateUtil.timeString(any())).thenReturn("14:35")
        ruleList.value = listOf(predictedLow(70.0, aheadMinutes = 30))
        readings(100.0)
        masterPrediction(prediction(100.0, 93.0, 86.0, 79.0, 65.0))

        evaluate()

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(BgAlert.PREDICTED_LOW)
        // The BG now too: the user sees it without opening AAPS
        assertThat(shown(alert.text!!)).isEqualTo("values_with_comma(bg_alarm_text(100 mg/dl), bg_alarm_predicted_text(14:35, 65 mg/dl))")
    }

    @Test
    fun `a low predicted later than the time ahead does not ring`() {
        ruleList.value = listOf(predictedLow(70.0, aheadMinutes = 20))
        readings(100.0)
        masterPrediction(prediction(100.0, 93.0, 86.0, 79.0, 72.0, 65.0))

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** Already low is the level rules' job; a predicted low then would ring twice for one low. */
    @Test
    fun `predicted low does not ring when BG is already below the threshold`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(68.0)
        masterPrediction(prediction(68.0, 64.0, 60.0))

        evaluate()

        assertThat(alerts.raised.map { it.kind }).doesNotContain(BgAlert.PREDICTED_LOW)
    }

    @Test
    fun `an old prediction is not used`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(100.0)
        masterPrediction(prediction(100.0, 80.0, 60.0, at = now - 20 * minute))

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** With carbs on board the carbs curve leads: the insulin curve alone would ring after every meal. */
    @Test
    fun `the carbs curve is used when there is one`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(100.0)
        val result = prediction(100.0, 80.0, 60.0)
        val iob = result.predictionsAsGv
        val cob = prediction(100.0, 110.0, 120.0, sensor = SourceSensor.COB_PREDICTION).predictionsAsGv
        val both = (iob + cob).toMutableList()
        whenever(result.predictionsAsGv).thenReturn(both)
        masterPrediction(result)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    @Test
    fun `a client uses the master's prediction`() {
        whenever(dateUtil.timeString(any())).thenReturn("14:35")
        whenever(config.APS).thenReturn(false)
        ruleList.value = listOf(predictedLow(70.0))
        readings(100.0)
        val result = prediction(100.0, 80.0, 60.0)
        whenever(processedDeviceStatusData.getAPSResult()).thenReturn(result)

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.PREDICTED_LOW)
    }

    /** The loop runs after a reading is stored: until then its prediction is the one of the reading before (S10+, 2026-12-22). */
    @Test
    fun `a prediction made before the newest reading does not ring`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(50.0, 110.0)
        // Made for the reading of 50, five minutes ago
        masterPrediction(prediction(50.0, 45.0, 40.0, at = now - 5 * minute))

        evaluate()

        assertThat(alerts.raised).isEmpty()

        // The loop has run for the new reading
        masterPrediction(prediction(110.0, 90.0, 60.0))

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.PREDICTED_LOW)
    }

    @Test
    fun `a predicted low stays on while the loop has not run for the new reading`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(100.0, newestAt = now - 5 * minute)
        masterPrediction(prediction(100.0, 80.0, 60.0, at = now - 5 * minute))
        evaluate()
        val first = alarm()

        readings(100.0, 95.0)
        evaluate()

        // Not ended and raised again: that would ring again for the same low
        assertThat(alerts.resolved).isEmpty()
        assertThat(alarm().kind).isEqualTo(BgAlert.PREDICTED_LOW)
        assertThat(alarm().raisedAt).isEqualTo(first.raisedAt)
    }

    /** The loop runs once per 5 minutes also with a 1-minute sensor: the readings in between use its result. */
    @Test
    fun `a 1-minute sensor uses the prediction of the loop run a few minutes before`() {
        whenever(dateUtil.timeString(any())).thenReturn("14:35")
        ruleList.value = listOf(predictedLow(70.0))
        readings = (0 until 8).map { i -> gv(now - i * minute, 100.0) }
        masterPrediction(prediction(100.0, 80.0, 60.0, at = now - 3 * minute))

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.PREDICTED_LOW)
    }

    @Test
    fun `a prediction made a few seconds before a reading with a clock a little ahead is used`() {
        ruleList.value = listOf(predictedLow(70.0))
        readings(100.0, newestAt = now + 30_000L)
        masterPrediction(prediction(100.0, 80.0, 60.0, at = now))

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.PREDICTED_LOW)
    }

    @Test
    fun `old rules without a type are level rules and every type is stored`() {
        val impl = BgAlarmRulesImpl(preferences, aapsLogger, mock<CoroutineScope>())
        val old = impl.parse("""[{"id":"a","direction":"LOW","thresholdMgdl":70.0,"severity":"WARNING"}]""")
        assertThat(old.single().type).isEqualTo(BgRuleType.LEVEL)

        val all = listOf(persistentHigh(180.0, 60), rate(BgDirection.LOW, 3.0), rate(BgDirection.HIGH, 2.5), predictedLow(70.0))
        assertThat(impl.parse(impl.toJson(all))).isEqualTo(all)
    }

    @Test
    fun `a rule that does not fit its type is dropped when read`() {
        val impl = BgAlarmRulesImpl(preferences, aapsLogger, mock<CoroutineScope>())

        val rules = impl.parse("""[{"id":"a","type":"PREDICTED_LOW","direction":"HIGH","thresholdMgdl":70.0,"severity":"WARNING"}]""")

        assertThat(rules).isEmpty()
    }

    // ---- one BG alarm (decided 2026-12-17) -----------------------------------------------------------

    /** A fall rang as low, falling fast and predicted low, each to be answered for one look at the BG. */
    @Test
    fun `every condition that holds makes one alarm, named by the most serious one`() {
        whenever(dateUtil.timeString(any())).thenReturn("14:35")
        ruleList.value = listOf(rate(BgDirection.LOW, 1.5), low(80.0), predictedLow(60.0))
        line(first = 138.0, perStep = -10.0, count = 7)
        masterPrediction(prediction(78.0, 68.0, 55.0))

        evaluate()

        assertThat(alerts.raised).hasSize(1)
        assertThat(alarm().kind).isEqualTo(BgAlert.LOW)
        assertThat(alarm().title).isEqualTo(BgAlert.LOW.title)
        assertThat(shown(alarm().text!!)).isEqualTo("bg_alarm_text_and_others(bg_alarm_text(78 mg/dl), values_with_comma(alert_kind_bg_predicted_low, alert_kind_bg_falling_fast))")
    }

    @Test
    fun `an Alarm gives the name before a Warning that is more serious`() {
        ruleList.value = listOf(low(80.0), rate(BgDirection.LOW, 1.5).copy(severity = AlertSeverity.CRITICAL))
        line(first = 138.0, perStep = -10.0, count = 7)

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.FALLING_FAST)
        assertThat(alarm().severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alarm().stage).isEqualTo(AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(6000, 920)))
    }

    @Test
    fun `the alarm goes on under another name when the most serious condition is over`() {
        ruleList.value = listOf(high(180.0), rate(BgDirection.LOW, 1.5))
        line(first = 280.0, perStep = -10.0, count = 7)
        evaluate()
        assertThat(alarm().kind).isEqualTo(BgAlert.FALLING_FAST)
        // A fall cannot wait an hour as a high can
        assertThat(alarm().silenceMinutes).isEqualTo(30)

        readings(230.0, 220.0, 220.0, 220.0, 220.0, 220.0)
        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.HIGH)
        assertThat(alarm().silenceMinutes).isEqualTo(60)
        assertThat(alerts.resolved).isEmpty()
    }

    /** The phones compare these numbers, and the alert core rings when one gets higher. */
    @Test
    fun `the stage tells which alarm it is and how far past the range BG is`() {
        fun stageWith(vararg rules: BgAlarmRule): AlertStage? {
            ruleList.value = rules.toList()
            evaluate()
            return alerts.active.value.singleOrNull()?.stage
        }
        readings(50.0)
        assertThat(stageWith()).isEqualTo(AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(7000, 1000)))
        readings(65.0)
        assertThat(stageWith(low(70.0))).isEqualTo(AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(6000, 930)))
        line(first = 270.0, perStep = 10.0, count = 7)
        assertThat(stageWith(high(180.0), high(250.0), rate(BgDirection.HIGH, 1.5)))
            .isEqualTo(AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(2000, 250)))
        line(first = 160.0, perStep = -10.0, count = 7)
        assertThat(stageWith(rate(BgDirection.LOW, 1.5))).isEqualTo(AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(4150, 0)))
        line(first = 300.0, perStep = -10.0, count = 7)
        assertThat(stageWith(high(180.0), rate(BgDirection.LOW, 1.5)))
            .isEqualTo(AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(4150, 0), high = AlertStage.Depth(2000, 180)))
    }

    /** The user chose on this phone that a low makes no sound. It must not take the sound of the fall with it. */
    @Test
    fun `a kind that is silent on this phone does not give the name while another one rings`() {
        ruleList.value = listOf(low(80.0), rate(BgDirection.LOW, 1.5))
        line(first = 138.0, perStep = -10.0, count = 7)
        alerts.choices.value = mapOf(BgAlert.LOW.id to AlertChoice.SILENT)

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.FALLING_FAST)
        assertThat(alarm().stage!!.low).isEqualTo(AlertStage.Depth(4150, 0))
        assertThat(shown(alarm().text!!)).contains("alert_kind_bg_low")
    }

    @Test
    fun `a kind that is off on this phone is not a part of the alarm`() {
        ruleList.value = listOf(low(80.0), rate(BgDirection.LOW, 1.5))
        line(first = 138.0, perStep = -10.0, count = 7)
        alerts.choices.value = mapOf(BgAlert.LOW.id to AlertChoice.OFF)
        evaluate()
        assertThat(alarm().kind).isEqualTo(BgAlert.FALLING_FAST)
        assertThat(shown(alarm().text!!)).doesNotContain("alert_kind_bg_low")

        alerts.choices.value = mapOf(BgAlert.LOW.id to AlertChoice.OFF, BgAlert.FALLING_FAST.id to AlertChoice.OFF)
        evaluate()
        assertThat(alerts.resolved).containsExactly(BgAlarmsImpl.KEY_GLUCOSE)
    }

    /** Rising fast above the high limit, dismissed on a client where High makes no sound: the master rang on (2026-12-31). */
    @Test
    fun `a high that is silent or off here goes with a Dismiss to the other phones`() {
        ruleList.value = listOf(high(180.0).copy(severity = AlertSeverity.CRITICAL), rate(BgDirection.HIGH, 1.5))
        line(first = 210.0, perStep = 10.0, count = 7)
        for (choice in listOf(AlertChoice.SILENT, AlertChoice.OFF)) {
            alerts.choices.value = mapOf(BgAlert.HIGH.id to choice)

            evaluate()

            assertThat(alarm().kind).isEqualTo(BgAlert.RISING_FAST)
            // What decides whether it rings again here
            assertThat(alarm().stage).isEqualTo(AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(1150, 0)))
            assertThat(alarm().sharedStage).isEqualTo(AlertStage(AlertSeverity.CRITICAL, high = AlertStage.Depth(2000, 180)))
        }
    }

    /** The user of this phone did not see that low, so the other phones ring on for it. */
    @Test
    fun `a low that is silent or off here does not go with a Dismiss to the other phones`() {
        ruleList.value = listOf(low(80.0), rate(BgDirection.LOW, 1.5))
        line(first = 138.0, perStep = -10.0, count = 7)
        for (choice in listOf(AlertChoice.SILENT, AlertChoice.OFF)) {
            alerts.choices.value = mapOf(BgAlert.LOW.id to choice)

            evaluate()

            assertThat(alarm().sharedStage).isEqualTo(alarm().stage)
            assertThat(alarm().sharedStage!!.low).isEqualTo(AlertStage.Depth(4150, 0))
        }
    }

    @Test
    fun `with every kind silent or paused the alarm is the most serious one`() {
        ruleList.value = listOf(low(80.0), rate(BgDirection.LOW, 1.5))
        line(first = 138.0, perStep = -10.0, count = 7)
        alerts.choices.value = mapOf(BgAlert.LOW.id to AlertChoice.SILENT)
        alerts.pauses.value = mapOf(BgAlert.FALLING_FAST.id to now + minute)

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.LOW)
    }

    /** The choice of the whole group counts too, and urgent low rings whatever is chosen. */
    @Test
    fun `urgent low gives the name also when the lows are off on this phone`() {
        ruleList.value = listOf(rate(BgDirection.LOW, 1.5))
        line(first = 110.0, perStep = -10.0, count = 7)
        alerts.choices.value = mapOf(BgAlert.LOW.group!!.id to AlertChoice.OFF)

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.URGENT_LOW)
        assertThat(shown(alarm().text!!)).isEqualTo("bg_alarm_text(50 mg/dl)")
    }

    /** With old readings no alarm starts or ends, but a choice of the user is followed at once. */
    @Test
    fun `a changed choice applies also when the readings are old`() {
        ruleList.value = listOf(low(70.0))
        readings(65.0)
        evaluate()

        readings(65.0, newestAt = now - 20 * minute)
        evaluate()
        assertThat(alarm().kind).isEqualTo(BgAlert.LOW)

        alerts.choices.value = mapOf(BgAlert.LOW.id to AlertChoice.OFF)
        evaluate()
        assertThat(alerts.active.value).isEmpty()
    }

    // ---- smart silence (step 2d) --------------------------------------------------------------------

    @Test
    fun `a silenced low does not ring again while BG comes back up`() {
        ruleList.value = listOf(low(70.0))
        readings(60.0, 62.0, 64.0, 66.0, 68.0)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 3 * minute

        evaluate()

        assertThat(alerts.snoozed).containsExactly(BgAlarmsImpl.KEY_GLUCOSE to 3 + BgAlarmsImpl.SMART_SILENCE_EXTEND_MINUTES)
    }

    @Test
    fun `a silenced high does not ring again while BG comes down`() {
        ruleList.value = listOf(high(250.0))
        readings(290.0, 285.0, 280.0, 275.0, 270.0)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 2 * minute

        evaluate()

        assertThat(alerts.snoozed.single().first).isEqualTo(BgAlarmsImpl.KEY_GLUCOSE)
    }

    /** It comes down so fast that it is an alarm of its own: coming back to the range is not the good news then. */
    @Test
    fun `a silenced high that falls fast is not silenced longer`() {
        // The high is the Alarm and gives the name, the fall is in the text
        ruleList.value = listOf(high(180.0).copy(severity = AlertSeverity.CRITICAL), rate(BgDirection.LOW, 2.0))
        line(first = 300.0, perStep = -12.0, count = 7)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 2 * minute

        evaluate()

        assertThat(alarm().kind).isEqualTo(BgAlert.HIGH)
        assertThat(alarm().stage!!.low).isNotNull()
        assertThat(alerts.snoozed).isEmpty()
    }

    @Test
    fun `a silenced low rings again when BG does not come back`() {
        ruleList.value = listOf(low(70.0))
        readings(65.0, 65.0, 66.0, 65.0, 65.0)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 3 * minute

        evaluate()

        assertThat(alerts.snoozed).isEmpty()
    }

    /** Only at the end of the silence: before that the next readings decide. */
    @Test
    fun `smart silence waits for the end of the silence`() {
        ruleList.value = listOf(low(70.0))
        readings(60.0, 62.0, 64.0, 66.0, 68.0)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 20 * minute

        evaluate()

        assertThat(alerts.snoozed).isEmpty()
    }

    @Test
    fun `urgent low is never silenced longer`() {
        readings(40.0, 42.0, 44.0, 46.0, 48.0)
        alerts.silenced[BgAlarmsImpl.KEY_GLUCOSE] = now + 3 * minute

        evaluate()

        assertThat(alerts.raised.last().kind).isEqualTo(BgAlert.URGENT_LOW)
        assertThat(alerts.snoozed).isEmpty()
    }

    // ---- The values the user sees ----

    /**
     * The buckets of the calculation for [readings], at their times, the newest [shownValues] last: a smoothed value
     * each, or with [calibrated] a calibrated one. [timeOffset] moves the bucket grid off the readings.
     */
    private fun buckets(vararg shownValues: Double, calibrated: Boolean = false, timeOffset: Long = 0L, filledGapAt: Long? = null) {
        val stored = readings.take(shownValues.size)
        val buckets = shownValues.reversed().mapIndexed { i, shown ->
            val at = stored[i].timestamp + timeOffset
            InMemoryGlucoseValue(
                timestamp = at, value = stored[i].value, smoothed = shown.takeUnless { calibrated }, calibrated = shown.takeIf { calibrated },
                filledGap = at == filledGapAt
            )
        }
        whenever(autosensDataStore.getBucketedDataTableCopy()).thenReturn(buckets.toMutableList())
    }

    /** Found on the Pixel (2026-12-10): one noisy reading rang urgent low while the screen showed BG above it. */
    @Test
    fun `a noisy reading below the threshold does not ring when the value shown is above it`() {
        readings(70.0, 62.0, 50.0)
        buckets(70.0, 63.0, 58.0)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** A calibration that moves the values down: the raw reading is above the threshold, the low is real. */
    @Test
    fun `a calibrated value below the threshold rings`() {
        readings(70.0, 64.0, 60.0)
        buckets(60.0, 54.0, 50.0, calibrated = true)

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.URGENT_LOW)
    }

    /** The bucket grid moves at a restart: the alert keeps the time of the stored reading, so a silence of it holds. */
    @Test
    fun `the alert's time is the stored reading's, not the bucket's`() {
        readings(80.0, 57.0, 52.0, 50.0)
        buckets(80.0, 57.0, 52.0, 50.0, timeOffset = 80_000L)

        evaluate()

        assertThat(alerts.raised.single().raisedAt).isEqualTo(now - 10 * minute)
    }

    /** The calculation does not run: the alarm must not wait for it. */
    @Test
    fun `the stored values are used when the values shown are far behind`() {
        readings(70.0, 60.0, 56.0, 52.0, 50.0)
        // Shown up to the reading 10 minutes ago only, and above the threshold there
        whenever(autosensDataStore.getBucketedDataTableCopy()).thenReturn(
            mutableListOf(
                InMemoryGlucoseValue(timestamp = now - 10 * minute, value = 56.0, smoothed = 60.0),
                InMemoryGlucoseValue(timestamp = now - 15 * minute, value = 60.0, smoothed = 62.0)
            )
        )

        evaluate()

        assertThat(alerts.raised.single().kind).isEqualTo(BgAlert.URGENT_LOW)
    }

    /** A new reading is stored before its calculation ends: until then the values of the reading before decide. */
    @Test
    fun `a new reading waits a moment for its value shown`() {
        readings(70.0, 62.0, 58.0, 50.0)
        // The newest reading has no bucket yet: the one before is shown, above the threshold
        whenever(autosensDataStore.getBucketedDataTableCopy()).thenReturn(
            mutableListOf(
                InMemoryGlucoseValue(timestamp = now - 5 * minute, value = 58.0, smoothed = 60.0),
                InMemoryGlucoseValue(timestamp = now - 10 * minute, value = 62.0, smoothed = 63.0)
            )
        )

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }

    /** A bucket that fills a gap is no reading: it does not ring. */
    @Test
    fun `a bucket that fills a gap does not ring`() {
        readings(70.0, 62.0, 58.0)
        buckets(70.0, 62.0, 50.0, filledGapAt = now)

        evaluate()

        assertThat(alerts.raised).isEmpty()
    }
}
