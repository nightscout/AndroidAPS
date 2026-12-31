package app.aaps.implementation.alerts

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.AlertStage
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlarmRule
import app.aaps.core.interfaces.alerts.BgAlarmRules
import app.aaps.core.interfaces.alerts.BgAlarms
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.BgDirection
import app.aaps.core.interfaces.alerts.BgRuleType
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.alerts.choiceAt
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant

/**
 * The core's own BG alarms (`_docs/ALARMS.md`, step 2), evaluated on every reading, on the master and on every
 * client, for every glucose source: a CGM driver raises no glucose alarm of its own. The rules look at the values the
 * user sees, calibrated and smoothed as on the overview ([shownReadings]).
 *
 * The rules:
 * - **Urgent low**: always on, protected, CRITICAL, all day, and it rings also in Do Not Disturb. Only its threshold
 *   is set ([UnitDoubleKey.AlertUrgentLow]). It exists only while AAPS reads the sensor itself
 *   ([UrgentLowAvailability]). With any other BG source only the user's own rules ring, also below its threshold.
 * - **The user's own rules** ([BgAlarmRules]): any number of each type ([BgRuleType]), each with a threshold, a
 *   severity, a time-of-day window and its silence length:
 *   - **level**, low and high, with how long it must last;
 *   - **persistent high**: high for a long time, with regular readings, and not coming down
 *     ([FALLING_MGDL_PER_MINUTE]);
 *   - **falling or rising fast**: a rate per minute. The average over the last [RATE_WINDOW_MS] and the last step
 *     ([STEP_WINDOW_MS]) must both be past it, so one noisy reading does not ring, and a fall that has stopped does
 *     not either. Per minute, so it works for 1-minute and 5-minute sensors alike;
 *   - **predicted low**: the loop's prediction goes below the threshold within the next minutes ([prediction]).
 *
 * The rules are the master's, synced to the clients; each phone decides only whether it rings (Ring, Silent or Off
 * per kind, and a protected kind always rings).
 *
 * **One BG alarm** (decided 2026-12-17, the user: "there should be only one BG alarm"). A fall could ring as low, falling
 * fast and predicted low, each with its own answer, for one look at the BG. Now every rule that matches is a part of one
 * alert ([KEY_GLUCOSE]): the most serious part names it, the others are in its text ([show]). One answer is for all of
 * them, and it rings again when its time is over, when it gets worse, or when BG goes to the other side of the range: the
 * alert core compares its [AlertStage]. Missed readings stay an alert of their own, because they say that there is no BG.
 *
 * **One part per slot** ([Slot]: low, high, persistent high, falling, rising, predicted low): the strongest rule that
 * matches, urgent low, then the lowest low; the highest high; the fastest rate.
 *
 * **The time of a level is its episode's**: the first reading of the run past the threshold, so it is the same after a
 * restart, and a silence the user gave it still holds. A rate or a prediction has no such start: its time is that of the
 * reading that raised it. When no rule matches any more the alert is over, and the next one rings.
 *
 * **"How long it must last"** counts from the first reading past the threshold. **It ends a little inside the
 * threshold** ([END_MARGIN_MGDL], for a rate [KEEP_RATE_FACTOR]), so readings that wobble around it do not ring again
 * and again. Old data neither raises nor ends it: telling the user that the data is old is the stale data alarm's job.
 * A reading from the future is not used (`_docs/CGM_DESIGN.md`, section 3).
 */
@SingleIn(AppScope::class)
@Inject
class BgAlarmsImpl(
    private val persistenceLayer: PersistenceLayer,
    private val preferences: Preferences,
    private val rules: BgAlarmRules,
    private val urgentLowAvailability: UrgentLowAvailability,
    private val alerts: Alerts,
    private val profileUtil: ProfileUtil,
    private val decimalFormatter: DecimalFormatter,
    private val notificationManager: NotificationManager,
    private val rh: TextResolver,
    private val dateUtil: DateUtil,
    private val config: Config,
    private val loop: Loop,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val iobCobCalculator: IobCobCalculator,
    private val rxBus: RxBus,
    private val aapsLogger: AAPSLogger,
    @ApplicationScope private val scope: CoroutineScope
) : BgAlarms {

    /** What the BG alarm can be made of: one part each, the strongest matching rule of the slot. */
    private enum class Slot(val kind: BgAlert) {

        LOW(BgAlert.LOW),
        HIGH(BgAlert.HIGH),
        PERSISTENT_HIGH(BgAlert.PERSISTENT_HIGH),
        FALLING(BgAlert.FALLING_FAST),
        RISING(BgAlert.RISING_FAST),
        PREDICTED_LOW(BgAlert.PREDICTED_LOW)
    }

    /** A rule as the evaluator sees it; urgent low is one, with its fixed properties. */
    private data class Level(
        val id: String,
        val kind: BgAlert,
        val type: BgRuleType,
        val direction: BgDirection,
        val thresholdMgdl: Double,
        val severity: AlertSeverity,
        val durationMinutes: Int,
        val breakThroughDnd: Boolean
    )

    /** A reading as the rules see it: the time of the stored reading, and the value the user sees for it ([shownReadings]). */
    internal class Reading(val timestamp: Long, val value: Double)

    /** What the rules look at in one evaluation: the readings, the newest first, and the loop's prediction. */
    private class Data(val readings: List<Reading>, val prediction: List<GV>, val now: Long) {

        val last: Reading get() = readings.first()
    }

    /** A part of the BG alarm: a rule that matches now, and since when. */
    private class Part(val level: Level, val since: Long)

    private val current = mutableMapOf<Slot, Part>()

    /** What the last evaluation looked at, or null before the first one. Old readings do not replace it. */
    private var lastData: Data? = null

    private var started = false

    /** When the BG alarms started: the stale data alarm waits a grace time after it, for the first reading to come. */
    internal var startedAt = 0L

    /** The time the stale data alert is booked for now, or null when none is booked. */
    private var staleBookedAt: Long? = null

    override fun start() {
        if (started) return
        started = true
        startedAt = dateUtil.now()
        scope.launch {
            // Not before the start sequence has run the database migrations; a slow start delays the alarms, it
            // must not lose them.
            while (!config.awaitInitialized()) aapsLogger.debug(LTag.BGSOURCE, "BG alarms wait for the app start")
            showIntroOnce()
            // The silences given for every phone (step 2f): the master's list, which it also keeps from its clients, and
            // a client's copy of it from the master's status doc. Each new one silences the same alarm here. The stored
            // ones first, before the first evaluation: an alarm raised at the start must not ring for a moment before
            // its silence is read (seen on the Pixel)
            applySharedSilences(preferences.get(StringNonKey.AlertSharedSilences))
            launch {
                preferences.observe(StringNonKey.AlertSharedSilences).collect { applySharedSilences(it) }
            }
            merge(
                persistenceLayer.observeChanges(GV::class).map { },
                // The values of a new reading are calibrated and smoothed (shownReadings)
                rxBus.toFlow(EventBucketedDataCreated::class).map { },
                preferences.observe(UnitDoubleKey.AlertUrgentLow).map { },
                // Another BG source: urgent low ends or can ring now, not at the next reading
                urgentLowAvailability.changes(),
                rules.rules.map { },
                // Which part names the alarm depends on what rings on this phone
                merge(alerts.choices.map { }, alerts.pauses.map { }),
                preferences.observe(IntKey.AlertsStaleDataThreshold).map { },
                // A new prediction: the loop ran on the master, a device status came on a client
                merge(rxBus.toFlow(EventLoopUpdateGui::class).map { }, rxBus.toFlow(EventNsClientStatusUpdated::class).map { })
                    .filter { usesPrediction() }
            ).onStart { emit(Unit) }.collect {
                try {
                    evaluate()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.BGSOURCE, "BG alarms not evaluated", e)
                }
            }
        }
    }

    private fun applySharedSilences(text: String) =
        SharedSilence.parse(text).filter { it.source == BgAlert.SOURCE }.forEach { alerts.applySharedSilence(it) }

    /** Raises, updates or ends the alerts from the readings now. Internal for the test. */
    internal suspend fun evaluate() {
        val now = dateUtil.now()
        val stored = persistenceLayer.getBgReadingsDataFromTime(now - LOOK_BACK_MS, ascending = false)
            .filter { it.isValid && it.timestamp <= now + FUTURE_TOLERANCE_MS }
            .sortedByDescending { it.timestamp }
        // Before the check for fresh data: old data is exactly the stale data alarm's case. Any stored reading ends it.
        evaluateStale(stored.firstOrNull() ?: persistenceLayer.getLastGlucoseValue()?.takeIf { it.isValid && it.timestamp <= now + FUTURE_TOLERANCE_MS }, now)
        val readings = shownReadings(stored)
        val last = readings.firstOrNull()
        if (last == null || now - last.timestamp > FRESH_MS) {
            // Old data does not end an alarm, but an urgent low that does not exist any more must not ring on
            if (!urgentLowAvailability.isAvailable() && current[Slot.LOW]?.level?.kind == BgAlert.URGENT_LOW) current.remove(Slot.LOW)
            lastData?.let { show(it) }
            return
        }
        val minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(SystemTimeZone.current()).let { it.hour * 60 + it.minute }
        val result = if (usesPrediction()) apsResult() else null
        val data = Data(readings, prediction(result, now), now)
        lastData = data
        // The loop runs for a new reading only after the reading is stored. Until then its prediction is the one of the
        // reading before: it rang a predicted low for a BG that had come up again (found on the S10+, 2026-12-22). So
        // predicted low stays as it is until the new prediction comes, a few seconds later.
        val loopBehind = result != null && data.prediction.isNotEmpty() && result.date < stored.first().timestamp - LOOP_BEHIND_MS
        for (slot in Slot.entries) {
            if (slot == Slot.PREDICTED_LOW && loopBehind) continue
            evaluate(slot, levels(slot, minuteOfDay), data)
        }
        show(data)?.let { smartSilence(it, data) }
    }

    /**
     * The readings the rules look at, the newest first, with the values the user sees: those of the overview and the
     * loop (`InMemoryGlucoseValue.recalculated`, calibrated and then smoothed). The stored values rang for a noisy
     * reading below a threshold that the screen showed above it (found on the Pixel, 2026-12-10), and they missed a
     * calibration: one that moves the values down could keep a real low quiet.
     *
     * Each value keeps the time of its stored reading, not of its bucket: the bucket grid can move at a restart, and
     * the time of a level alert must not, or a silence of it would not hold. A bucket that only fills a gap is no
     * reading, so a gap still ends an episode. The stored values when there is no such data, or it is more than
     * [SHOWN_LAG_MAX_MS] behind the stored readings: the calculation does not run, and an alarm must not wait for it.
     * A new reading is evaluated twice: when it is stored, with the values of the reading before (no change), and with
     * its own values when the calculation is done ([EventBucketedDataCreated]).
     */
    private fun shownReadings(stored: List<GV>): List<Reading> {
        val newest = stored.firstOrNull() ?: return emptyList()
        val shown = iobCobCalculator.ads.getBucketedDataTableCopy().orEmpty()
            .filter { !it.filledGap }
            .mapNotNull { bucket ->
                stored.minByOrNull { abs(it.timestamp - bucket.timestamp) }
                    ?.takeIf { abs(it.timestamp - bucket.timestamp) <= BUCKET_MATCH_MS }
                    ?.let { Reading(it.timestamp, bucket.recalculated) }
            }
            .distinctBy { it.timestamp }
            .sortedByDescending { it.timestamp }
        if (shown.isEmpty() || newest.timestamp - shown.first().timestamp > SHOWN_LAG_MAX_MS) {
            return stored.map { Reading(it.timestamp, it.value) }
        }
        return shown
    }

    private fun usesPrediction() = rules.rules.value.any { it.enabled && it.type == BgRuleType.PREDICTED_LOW }

    /** The loop's newest result: the master's own loop, or on a client the master's, from its device status. */
    private fun apsResult(): APSResult? = if (config.APS) loop.lastRun?.constraintsProcessed else processedDeviceStatusData.getAPSResult()

    /**
     * The prediction of the loop's [result], oldest point first, or empty when there is none or it is older than [FRESH_MS].
     * Of the loop's curves: with carbs on board the carbs curve, else the unannounced meal curve, else the insulin curve -
     * the one the loop itself leads with. Never the zero-temp curve: it is the worst case the loop guards against, not
     * what it expects.
     */
    private fun prediction(result: APSResult?, now: Long): List<GV> {
        if (result == null) return emptyList()
        if (now - result.date > FRESH_MS || result.date > now + FUTURE_TOLERANCE_MS) return emptyList()
        val all = result.predictionsAsGv
        return listOf(SourceSensor.COB_PREDICTION, SourceSensor.UAM_PREDICTION, SourceSensor.IOB_PREDICTION)
            .firstNotNullOfOrNull { curve -> all.filter { it.sourceSensor == curve }.takeIf { it.isNotEmpty() } }
            ?.sortedBy { it.timestamp }
            ?: emptyList()
    }

    /**
     * The stale data alarm (`_docs/ALARMS.md`, step 2b): a booked alert at the last reading plus the threshold, booked
     * again at every reading, so it rings only when no reading came in time - also when the app does not run then
     * (Android wakes it, iOS rings its notification). A new reading ends it. After a start it waits [STALE_GRACE_MS]
     * for the first reading. Booked also while its kind is Off on this phone, which is its default: the core then puts
     * nothing on the phone and shows nothing, and turning it on needs no new reading. No reading at all: nothing booked.
     */
    private fun evaluateStale(last: GV?, now: Long) {
        if (last == null) {
            if (staleBookedAt != null) {
                alerts.unschedule(BgAlert.SOURCE, KEY_STALE)
                staleBookedAt = null
            }
            resolveIfActive(KEY_STALE)
            return
        }
        val dueAt = last.timestamp + preferences.get(IntKey.AlertsStaleDataThreshold) * 60_000L
        // A reading in time: the readings came back, the alarm of the last gap is over
        if (now < dueAt) resolveIfActive(KEY_STALE)
        val at = maxOf(dueAt, startedAt + STALE_GRACE_MS)
        if (staleBookedAt == at) return
        if (alerts.schedule(staleAlert(last, at), at)) staleBookedAt = at
        else aapsLogger.error(LTag.BGSOURCE, "Stale data alarm not booked: the phone cannot book it")
    }

    private fun resolveIfActive(key: String) {
        if (alerts.active.value.any { it.source == BgAlert.SOURCE && it.key == key }) alerts.resolve(BgAlert.SOURCE, key)
    }

    private fun staleAlert(last: GV, at: Long) = Alert(
        kind = BgAlert.STALE,
        key = KEY_STALE,
        severity = AlertSeverity.CRITICAL,
        title = BgAlert.STALE.title,
        text = InterfacesStrings.bg_alarm_stale_text.withArgs(dateUtil.timeString(last.timestamp)),
        // The time of the gap: the same gap is the same alert, so a silence of it holds
        raisedAt = at,
        lifetime = AlertLifetime.CONDITION,
        silenceMinutes = BgAlert.STALE.silenceMinutes
    )

    private fun slotOf(rule: BgAlarmRule): Slot = when (rule.type) {
        BgRuleType.LEVEL           -> if (rule.direction == BgDirection.LOW) Slot.LOW else Slot.HIGH
        BgRuleType.PERSISTENT_HIGH -> Slot.PERSISTENT_HIGH
        BgRuleType.RATE            -> if (rule.direction == BgDirection.LOW) Slot.FALLING else Slot.RISING
        BgRuleType.PREDICTED_LOW   -> Slot.PREDICTED_LOW
    }

    /** The rules of [slot] that apply now, the strongest first. */
    private fun levels(slot: Slot, minuteOfDay: Int): List<Level> {
        val own = rules.rules.value
            .filter { it.enabled && slotOf(it) == slot && it.appliesAt(minuteOfDay) }
            .map {
                Level(
                    id = it.id, kind = slot.kind, type = it.type, direction = it.direction, thresholdMgdl = it.thresholdMgdl,
                    severity = it.severity, durationMinutes = it.durationMinutes, breakThroughDnd = false
                )
            }
        val all = if (slot == Slot.LOW && urgentLowAvailability.isAvailable()) listOf(urgentLow()) + own else own
        return all.sortedByDescending { strength(it) }
    }

    private fun urgentLow() = Level(
        id = URGENT_LOW_ID, kind = BgAlert.URGENT_LOW, type = BgRuleType.LEVEL, direction = BgDirection.LOW,
        thresholdMgdl = profileUtil.convertToMgdlDetect(preferences.get(UnitDoubleKey.AlertUrgentLow)),
        severity = AlertSeverity.CRITICAL, durationMinutes = 0, breakThroughDnd = true
    )

    /** Which rule of [slot] is a part of the BG alarm now, if any. */
    private fun evaluate(slot: Slot, levels: List<Level>, data: Data) {
        val before = current[slot]
        // The strongest rule whose condition holds now
        val winner = levels.firstOrNull { raises(it, data) }
        // The rule that rings now stays while it holds - as the rule is now: an edited threshold applies at once
        // (found on the Pixel: the old threshold kept the alert on)
        val keep = before?.level?.let { old -> levels.firstOrNull { it.id == old.id } }?.takeIf { holds(it, data) }
        val level = when {
            winner == null                     -> keep
            keep == null                       -> winner
            // A weaker rule does not take over from a stronger one while that one is still on
            strength(winner) >= strength(keep) -> winner
            else                               -> keep
        }
        if (level == null) {
            if (current.remove(slot) != null) aapsLogger.info(LTag.BGSOURCE, "BG alarm ${slot.kind.id} over: ${data.last.value} mg/dl")
            return
        }
        val since = when {
            // The same occurrence: a weaker rule after a stronger one, or the same rule again
            before != null && strength(level) <= strength(before.level) -> before.since
            else                                                       -> since(level, data)
        }
        current[slot] = Part(level, since)
    }

    /**
     * Raises, updates or ends the one BG alarm from its parts now ([current]).
     *
     * Named by the most serious part that rings on this phone, an Alarm before a Warning. A kind that only shows a card here,
     * by the user's choice or a pause, is in the text, but it must not decide whether the others ring. One that is off here is
     * not there at all. With nothing that rings, the silent ones make a quiet card.
     *
     * A Dismiss is for the other phones too, where a high that is silent or off here may ring. It is for the glucose that the
     * user looked at, so it takes such a high with it ([Alert.sharedStage], 2026-12-31): with rising fast alone, the master
     * rang on. Not a low that is silent or off here: a low that is there rings on until somebody answers it as one.
     *
     * @return the alert, or null when there is none
     */
    private fun show(data: Data): Alert? {
        val now = dateUtil.now()
        val here = current.values.map { it to alerts.choiceAt(it.level.kind, now) }.filter { (_, choice) -> choice != AlertChoice.OFF }
        val parts = here.filter { (_, choice) -> choice.rings }.ifEmpty { here }.map { (part, _) -> part }
        val top = parts.minWithOrNull(compareBy({ it.level.severity }, { -it.level.kind.seriousness }))
        if (top == null) {
            resolveIfActive(KEY_GLUCOSE)
            return null
        }
        val others = here.map { (part, _) -> part.level.kind }.filter { it != top.level.kind }.sortedByDescending { it.seriousness }
        return Alert(
            kind = top.level.kind,
            key = KEY_GLUCOSE,
            severity = top.level.severity,
            title = top.level.kind.title,
            text = textOf(top.level, others, data),
            raisedAt = top.since,
            lifetime = AlertLifetime.CONDITION,
            // A high may wait an hour, but not when a low is there too
            silenceMinutes = parts.minOf { it.level.kind.silenceMinutes },
            breakThroughDnd = parts.any { it.level.breakThroughDnd },
            stage = stageOf(parts.map { it.level }),
            sharedStage = stageOf((parts + current.values.filter { it.level.direction == BgDirection.HIGH }).map { it.level })
        ).also { alerts.raise(it) }
    }

    /** How bad the BG alarm is with [levels]. */
    private fun stageOf(levels: List<Level>): AlertStage {
        fun side(direction: BgDirection) = levels.filter { it.direction == direction }.takeIf { it.isNotEmpty() }
            ?.let { side -> AlertStage.Depth(side.maxOf { seriousness(it) }, side.maxOf { reach(it) }) }
        return AlertStage(levels.minOf { it.severity }, low = side(BgDirection.LOW), high = side(BgDirection.HIGH))
    }

    /**
     * Which alarm [level] is, and how strong. Of a level only which one: how far BG is, is its [reach]. So a high at a higher
     * threshold is worse than a persistent high at a lower one, though persistent high is the more serious of the two.
     */
    private fun seriousness(level: Level): Int = level.kind.seriousness * AlertStage.KIND_STEP + when (level.type) {
        BgRuleType.LEVEL, BgRuleType.PERSISTENT_HIGH -> 0
        BgRuleType.RATE                              -> (level.thresholdMgdl * 100).roundToInt().coerceIn(0, 999)
        BgRuleType.PREDICTED_LOW                     -> (1000 - level.thresholdMgdl).roundToInt().coerceIn(0, 999)
    }

    /** How far past the range BG is when [level] matches: the threshold it is past. A rate and a prediction are past none. */
    private fun reach(level: Level): Int = when {
        level.kind == BgAlert.URGENT_LOW                                           -> 1000
        level.type == BgRuleType.RATE || level.type == BgRuleType.PREDICTED_LOW -> 0
        level.direction == BgDirection.LOW                                         -> (1000 - level.thresholdMgdl).roundToInt().coerceIn(0, 999)
        else                                                                       -> level.thresholdMgdl.roundToInt()
    }

    /**
     * Smart silence (`_docs/ALARMS.md`, step 2d): a silenced low or high does not ring again while BG already moves
     * back towards the range. When the silence ends before the next reading can tell ([SMART_SILENCE_WINDOW_MS]), and
     * both the average over the last [RATE_WINDOW_MS] and the last step move back by at least
     * [SMART_SILENCE_MGDL_PER_MINUTE], the silence is made [SMART_SILENCE_EXTEND_MINUTES] longer than its end. It is
     * checked again at every reading, so the alert rings once BG stops coming back. Never for urgent low, and not for
     * a rate or a prediction: those end by themselves when BG turns. Not for a high that comes down into falling fast.
     */
    private fun smartSilence(alert: Alert, data: Data) {
        if (alert.kind !in SMART_SILENCE_KINDS) return
        val low = alert.kind == BgAlert.LOW
        if ((alert.stage?.low != null) != low) return
        val until = alerts.silencedUntil(BgAlert.SOURCE, KEY_GLUCOSE)
        if (until == 0L || until - data.now > SMART_SILENCE_WINDOW_MS) return
        val average = averageRate(data.readings, RATE_WINDOW_MS, RATE_MIN_SPAN_MS) ?: return
        val step = averageRate(data.readings, STEP_WINDOW_MS, STEP_MIN_SPAN_MS) ?: return
        // Towards the range: up for a low, down for a high
        val towardsRange = if (low) 1.0 else -1.0
        if (average * towardsRange < SMART_SILENCE_MGDL_PER_MINUTE || step * towardsRange < SMART_SILENCE_MGDL_PER_MINUTE) return
        val minutes = ((until - data.now) / 60_000L).toInt() + SMART_SILENCE_EXTEND_MINUTES
        aapsLogger.info(LTag.BGSOURCE, "BG alarm ${alert.kind.id}: BG moves back to the range, silence longer by $SMART_SILENCE_EXTEND_MINUTES min")
        alerts.snooze(BgAlert.SOURCE, KEY_GLUCOSE, minutes)
    }

    /** How strong a rule is in its slot: the further from the range or the faster, the stronger; urgent low the strongest. */
    private fun strength(level: Level): Double = when {
        level.kind == BgAlert.URGENT_LOW    -> Double.MAX_VALUE
        level.type == BgRuleType.RATE       -> level.thresholdMgdl
        level.direction == BgDirection.LOW  -> -level.thresholdMgdl
        else                                -> level.thresholdMgdl
    }

    /**
     * Whether [level] starts ringing now. A level rule at the first reading past its threshold, never later: a false
     * low (lying on the sensor) ends by itself when BG is back, and "only if it stays high" is persistent high
     * (decided 2026-11-27).
     */
    private fun raises(level: Level, data: Data): Boolean = when (level.type) {
        BgRuleType.LEVEL           -> runStart(data.readings, level, margin = 0.0) != null
        BgRuleType.PERSISTENT_HIGH -> {
            val since = runStart(data.readings, level, margin = 0.0)
            since != null && data.last.timestamp - since >= level.durationMinutes * 60_000L && regular(data.readings, since) &&
                (averageRate(data.readings, RATE_WINDOW_MS, RATE_MIN_SPAN_MS) ?: 0.0) > -FALLING_MGDL_PER_MINUTE
        }

        BgRuleType.RATE            -> {
            val average = averageRate(data.readings, RATE_WINDOW_MS, RATE_MIN_SPAN_MS)
            val step = averageRate(data.readings, STEP_WINDOW_MS, STEP_MIN_SPAN_MS)
            average != null && step != null && pastRate(level, average, 1.0) && pastRate(level, step, 1.0)
        }

        BgRuleType.PREDICTED_LOW   -> data.last.value >= level.thresholdMgdl && predictedBelow(level.thresholdMgdl, level, data) != null
    }

    /** Whether [level], ringing now, stays on: a little inside its threshold still holds. */
    private fun holds(level: Level, data: Data): Boolean = when (level.type) {
        BgRuleType.LEVEL, BgRuleType.PERSISTENT_HIGH -> runStart(data.readings, level, END_MARGIN_MGDL) != null
        BgRuleType.RATE                              -> averageRate(data.readings, RATE_WINDOW_MS, RATE_MIN_SPAN_MS)?.let { pastRate(level, it, KEEP_RATE_FACTOR) } == true
        // Already low: the level rules' job from now on
        BgRuleType.PREDICTED_LOW                     -> data.last.value >= level.thresholdMgdl - END_MARGIN_MGDL &&
            predictedBelow(level.thresholdMgdl + END_MARGIN_MGDL, level, data) != null
    }

    /** The time of a new occurrence of [level]. */
    private fun since(level: Level, data: Data): Long = when (level.type) {
        BgRuleType.LEVEL, BgRuleType.PERSISTENT_HIGH -> runStart(data.readings, level, END_MARGIN_MGDL) ?: data.last.timestamp
        BgRuleType.RATE, BgRuleType.PREDICTED_LOW    -> data.last.timestamp
    }

    /** Whether the readings from [from] to the newest came without a gap longer than [REGULAR_GAP_MS]. */
    private fun regular(readings: List<Reading>, from: Long): Boolean =
        readings.takeWhile { it.timestamp >= from }.zipWithNext().all { (newer, older) -> newer.timestamp - older.timestamp <= REGULAR_GAP_MS }

    private fun pastRate(level: Level, rate: Double, factor: Double): Boolean = when (level.direction) {
        BgDirection.LOW  -> rate <= -level.thresholdMgdl * factor
        BgDirection.HIGH -> rate >= level.thresholdMgdl * factor
    }

    /**
     * The first point of the prediction below [thresholdMgdl] from now until the rule's look-ahead
     * ([BgAlarmRule.durationMinutes]), or null when there is none.
     */
    private fun predictedBelow(thresholdMgdl: Double, level: Level, data: Data): GV? =
        data.prediction.firstOrNull { it.timestamp in data.now..data.now + level.durationMinutes * 60_000L && it.value < thresholdMgdl }

    /**
     * The first reading of the run past the threshold that ends with the newest reading, or null when the newest is
     * not past it. With [margin] the run also takes readings that are only a little inside: the end margin. A long gap
     * ends the run.
     */
    private fun runStart(readings: List<Reading>, level: Level, margin: Double): Long? {
        fun past(value: Double) = when (level.direction) {
            BgDirection.LOW  -> value < level.thresholdMgdl + margin
            BgDirection.HIGH -> value > level.thresholdMgdl - margin
        }
        if (!past(readings.first().value)) return null
        var start = readings.first().timestamp
        for (reading in readings.drop(1)) {
            if (!past(reading.value) || start - reading.timestamp > MAX_GAP_MS) break
            start = reading.timestamp
        }
        return start
    }

    /** The BG now, what [level] adds to it, and the names of the [others]. */
    private fun textOf(level: Level, others: List<BgAlert>, data: Data): TextRef {
        val bg = profileUtil.fromMgdlToStringWithUnits(data.last.value)
        val text = when (level.type) {
            BgRuleType.LEVEL, BgRuleType.PERSISTENT_HIGH -> InterfacesStrings.bg_alarm_text.withArgs(bg)
            BgRuleType.RATE                              -> averageRate(data.readings, RATE_WINDOW_MS, RATE_MIN_SPAN_MS)
                ?.let { InterfacesStrings.bg_alarm_rate_text.withArgs(bg, rateInUnits(abs(it)), profileUtil.unitLabel) }
                ?: InterfacesStrings.bg_alarm_text.withArgs(bg)

            BgRuleType.PREDICTED_LOW                     -> predictedBelow(level.thresholdMgdl + END_MARGIN_MGDL, level, data)
                ?.let {
                    InterfacesStrings.values_with_comma.withArgs(
                        rh.gs(InterfacesStrings.bg_alarm_text.withArgs(bg)),
                        rh.gs(InterfacesStrings.bg_alarm_predicted_text.withArgs(dateUtil.timeString(it.timestamp), profileUtil.fromMgdlToStringWithUnits(it.value)))
                    )
                }
                ?: InterfacesStrings.bg_alarm_text.withArgs(bg)
        }
        if (others.isEmpty()) return text
        val names = others.map { rh.gs(it.title) }.reduce { names, name -> rh.gs(InterfacesStrings.values_with_comma.withArgs(names, name)) }
        return InterfacesStrings.bg_alarm_text_and_others.withArgs(rh.gs(text), names)
    }

    /** A rate in mg/dl per minute in the user's units: mmol/l needs two decimals (3 mg/dl is 0.17 mmol/l). */
    private fun rateInUnits(mgdlPerMinute: Double): String {
        val value = profileUtil.fromMgdlToUnits(mgdlPerMinute)
        return if (profileUtil.units == GlucoseUnit.MGDL) decimalFormatter.to1Decimal(value) else decimalFormatter.to2Decimal(value)
    }

    /**
     * One card after the update: AAPS has BG alarms of its own now. It tells about urgent low only where that one exists.
     * Internal for the test.
     */
    internal fun showIntroOnce() {
        if (preferences.get(BooleanNonKey.BgAlarmsIntroShown)) return
        preferences.put(BooleanNonKey.BgAlarmsIntroShown, true)
        val text = if (urgentLowAvailability.isAvailable()) InterfacesStrings.bg_alarms_intro_own_sensor else InterfacesStrings.bg_alarms_intro
        notificationManager.post(NotificationId.BG_ALARMS_INTRO, rh.gs(text))
    }

    companion object {

        /** The key of the one BG alarm, whatever rules it is made of. */
        const val KEY_GLUCOSE = "glucose"

        /** The key of the stale data alert. */
        const val KEY_STALE = "stale"

        /** After a start, the stale data alarm waits this long for the first reading (the old pre-snooze). */
        const val STALE_GRACE_MS = 5 * 60_000L

        private const val URGENT_LOW_ID = "urgent_low"

        /** Long enough for the longest "how long it must last" of a rule, and for the episode to start in it. */
        private const val LOOK_BACK_MS = 6 * 60 * 60_000L

        /** A newer reading than this is from the future: not used, neither to raise nor to end an alarm. */
        private const val FUTURE_TOLERANCE_MS = 60_000L

        /**
         * A loop result this much older than the newest reading is the one of the reading before, and a new one comes in
         * seconds. The loop runs once per 5 minutes, for a new 5-minute bucket, a few seconds after its reading is stored -
         * also with a 1-minute sensor, whose readings in between use the result they have (`PostCalculationRunner`).
         */
        private const val LOOP_BEHIND_MS = 4 * 60_000L

        /** Readings, and a prediction, older than this are old data: the stale data alarm's job, not a level alarm's. */
        private const val FRESH_MS = 15 * 60_000L

        /** A gap this long between two readings ends an episode. */
        private const val MAX_GAP_MS = 15 * 60_000L

        /**
         * A bucket holds the value of the stored reading this close to it: the bucket grid is up to 90 s off the
         * readings of a 5-minute sensor, and a bucket of a 1-minute sensor is at most 30 s from one.
         */
        private const val BUCKET_MATCH_MS = 150_000L

        /**
         * The shown values may be this far behind the stored readings before the stored values are used: one reading
         * of a 5-minute sensor, late, or a bucket step of a 1-minute sensor, while the calculation runs for the newest.
         */
        private const val SHOWN_LAG_MAX_MS = 8 * 60_000L

        /** Persistent high needs regular readings: no gap longer than this (one missed 5-minute reading is fine). */
        private const val REGULAR_GAP_MS = 11 * 60_000L

        /** An alarm ends this far inside its threshold, so readings around it do not ring again and again. */
        const val END_MARGIN_MGDL = 5.0

        /** The rate is the average over this time ... */
        const val RATE_WINDOW_MS = 15 * 60_000L

        /** ... over at least this long, so a few readings after a gap do not make a rate. */
        private const val RATE_MIN_SPAN_MS = 10 * 60_000L

        /** The last step: the change over this time, one step of a 5-minute sensor, five of a 1-minute one. */
        const val STEP_WINDOW_MS = 6 * 60_000L

        private const val STEP_MIN_SPAN_MS = 2 * 60_000L

        /** A rate alert stays on while the average rate is still this part of the rule's rate. */
        const val KEEP_RATE_FACTOR = 0.75

        /** Smart silence: BG must move back to the range at least this fast (15 mg/dl an hour). */
        const val SMART_SILENCE_MGDL_PER_MINUTE = 0.25

        /** Smart silence acts when the silence ends within this time: before the next 5-minute reading could tell. */
        const val SMART_SILENCE_WINDOW_MS = 6 * 60_000L

        /** Smart silence makes the silence this much longer than its end; the next reading decides again. */
        const val SMART_SILENCE_EXTEND_MINUTES = 5

        private val SMART_SILENCE_KINDS = setOf<AlertKind>(BgAlert.LOW, BgAlert.HIGH, BgAlert.PERSISTENT_HIGH)

        /** Persistent high does not start while BG comes down faster than this (30 mg/dl an hour): it is being treated. */
        const val FALLING_MGDL_PER_MINUTE = 0.5

        /**
         * The change of BG per minute over the last [windowMs] (the least squares line through the readings, newest
         * first in [readings]), or null when the readings in it span less than [minSpanMs].
         */
        internal fun averageRate(readings: List<Reading>, windowMs: Long, minSpanMs: Long): Double? {
            val newest = readings.firstOrNull()?.timestamp ?: return null
            val points = readings.takeWhile { newest - it.timestamp <= windowMs }
            if (points.size < 2 || newest - points.last().timestamp < minSpanMs) return null
            val xs = points.map { (it.timestamp - newest) / 60_000.0 }
            val meanX = xs.average()
            val meanY = points.map { it.value }.average()
            val sxx = xs.sumOf { (it - meanX) * (it - meanX) }
            val sxy = xs.indices.sumOf { (xs[it] - meanX) * (points[it].value - meanY) }
            return sxy / sxx
        }
    }
}

/** The BG alarms in the alert settings, always shown. Urgent low is there only while it exists ([UrgentLowAvailability]). */
@ContributesIntoSet(AppScope::class, binding = binding<AlertKindCatalogue>())
@Inject
class BgAlertCatalogue(private val urgentLowAvailability: UrgentLowAvailability) : AlertKindCatalogue {

    override val title: TextRef = InterfacesStrings.alert_kinds_group_bg
    override val kinds: List<AlertKind> = BgAlert.entries
    override fun inUse(): Boolean = true
    override fun kindsInUse(): List<AlertKind> = if (urgentLowAvailability.isAvailable()) kinds else kinds - BgAlert.URGENT_LOW
}
