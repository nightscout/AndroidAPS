package app.aaps.plugins.sync.tidepool.comm

import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.sync.tidepool.compose.TidepoolRepository
import app.aaps.plugins.sync.tidepool.elements.BasalElement
import app.aaps.plugins.sync.tidepool.elements.BaseElement
import app.aaps.plugins.sync.tidepool.elements.BloodGlucoseElement
import app.aaps.plugins.sync.tidepool.elements.BolusElement
import app.aaps.plugins.sync.tidepool.elements.NoteElement
import app.aaps.plugins.sync.tidepool.elements.ProfileElement
import app.aaps.plugins.sync.tidepool.elements.SensorGlucoseElement
import app.aaps.plugins.sync.tidepool.elements.WizardElement
import app.aaps.plugins.sync.tidepool.keys.TidepoolLongNonKey
import app.aaps.plugins.sync.tidepool.utils.GsonInstance
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import java.util.LinkedList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Instant

@SingleIn(AppScope::class)
@Inject
class UploadChunk(
    private val preferences: Preferences,
    private val tidepoolRepository: TidepoolRepository,
    private val aapsLogger: AAPSLogger,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val activePlugin: ActivePlugin,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    private val config: Config,
    private val rh: TextResolver
) {

    companion object {

        // One of the origin types of the Tidepool data model: application, device, manual, service
        internal const val ORIGIN_TYPE_APPLICATION = "application"

        // Tidepool asks to upload "in chunks of 1,000 records". The time window can hold more: a full
        // sync sends up to 7 days, which is over 2000 CGM values alone.
        internal const val MAX_RECORDS_PER_UPLOAD = 1000

        // A copy of a note closer than this to the original is the same note
        internal val NOTE_COPY_WINDOW = T.hours(1).msecs()

        // The English text of the note AAPS writes on start (CoreUiStrings.androidaps_start)
        private const val APP_START_NOTE_ENGLISH = "AAPS started"

        /** A note found in the database, before it is picked for upload */
        internal data class NoteCandidate(val timestamp: Long, val text: String, val source: String)

        /**
         * One Tidepool note per note the user wrote. The bolus wizard writes the same text to the bolus, to the
         * carbs (at a later time when the carbs are delayed) and sometimes to a careportal event. So the bolus
         * note is always kept, a carbs note only when no bolus note with the same text is within
         * [NOTE_COPY_WINDOW], and an event note only when no bolus or carbs note with the same text is.
         */
        internal fun pickNotes(bolus: List<NoteCandidate>, carbs: List<NoteCandidate>, events: List<NoteCandidate>): List<NoteCandidate> {
            fun List<NoteCandidate>.hasCopyOf(note: NoteCandidate) =
                any { it.text.trim() == note.text.trim() && abs(it.timestamp - note.timestamp) <= NOTE_COPY_WINDOW }

            val keptCarbs = carbs.filterNot { bolus.hasCopyOf(it) }
            val keptEvents = events.filterNot { bolus.hasCopyOf(it) || keptCarbs.hasCopyOf(it) || carbs.hasCopyOf(it) }
            return bolus + keptCarbs + keptEvents
        }
    }

    private val maxUploadSize = T.days(7).msecs() // don't change this

    /**
     * The records of the next time window, as JSON batches of at most [MAX_RECORDS_PER_UPLOAD] records.
     * Empty when the window holds nothing. The caller sends all batches before it moves [getLastEnd].
     */
    suspend fun getNext(session: Session?): List<String>? {
        session ?: return null

        session.start = getLastEnd()
        // do not upload last 3h, TBR can be still running
        session.end = min(session.start + maxUploadSize, dateUtil.now() - T.hours(3).msecs())

        val batches = getBatches(session.start, session.end)
        if (batches.isEmpty()) {
            aapsLogger.debug(LTag.TIDEPOOL, "No records in this time period, setting start to best end time")
            setLastEnd(session.end)
        }
        return batches
    }

    /** The records between [start] and [end] as JSON batches of at most [MAX_RECORDS_PER_UPLOAD] records. */
    internal suspend fun getBatches(start: Long, end: Long): List<String> =
        records(start, end).orEmpty().chunked(MAX_RECORDS_PER_UPLOAD).map { GsonInstance.defaultGsonInstance().toJson(it) }

    /** All records between [start] and [end] as one JSON array, or "" for a window that is not valid. */
    suspend fun get(start: Long, end: Long): String =
        records(start, end)?.let { GsonInstance.defaultGsonInstance().toJson(it) } ?: ""

    private suspend fun records(start: Long, end: Long): List<BaseElement>? {

        aapsLogger.debug(LTag.TIDEPOOL, "Syncing data between: " + dateUtil.dateAndTimeString(start) + " -> " + dateUtil.dateAndTimeString(end))
        if (end <= start) {
            aapsLogger.debug(LTag.TIDEPOOL, "End is <= start: " + dateUtil.dateAndTimeString(start) + " " + dateUtil.dateAndTimeString(end))
            return null
        }
        if (end - start > maxUploadSize) {
            aapsLogger.debug(LTag.TIDEPOOL, "More than max range - rejecting")
            return null
        }

        val records = LinkedList<BaseElement>()

        records.addAll(getTreatments(start, end))
        records.addAll(getNotes(start, end))
        records.addAll(getBloodTests(start, end))
        records.addAll(getBasals(start, end))
        records.addAll(getBgReadings(start, end))
        records.addAll(getProfiles(start, end))

        // One device for all records: Tidepool groups data by deviceId, and the pump settings used this id
        // already. Before, only they had one, so Tidepool could not tie them to the rest of the data.
        val deviceId = "${TidepoolUploader.DEVICE_NAME}:${activePlugin.activePump.serialNumber()}"
        // Tidepool asks for name and type next to the origin id, and it recognises the sending app by
        // origin.name, as it does for Loop and Trio. The deduplicator uses only the id.
        records.forEach { record ->
            record.deviceId = deviceId
            record.origin?.apply {
                name = config.APPLICATION_ID
                version = config.VERSION_NAME
                type = ORIGIN_TYPE_APPLICATION
            }
        }

        return records
    }

    fun getLastEnd(): Long {
        val result = preferences.get(TidepoolLongNonKey.LastEnd)
        return max(result, dateUtil.now() - T.months(2).msecs())
    }

    fun setLastEnd(time: Long) {
        if (time > getLastEnd()) {
            preferences.put(TidepoolLongNonKey.LastEnd, time)
            val friendlyEnd = dateUtil.dateAndTimeString(time)
            tidepoolRepository.addLog("Marking uploaded data up to $friendlyEnd")
            aapsLogger.debug(LTag.TIDEPOOL, "Updating last end to: " + dateUtil.dateAndTimeString(time))
        } else {
            aapsLogger.debug(LTag.TIDEPOOL, "Cannot set last end to: " + dateUtil.dateAndTimeString(time) + " vs " + dateUtil.dateAndTimeString(getLastEnd()))
        }
    }

    private suspend fun getTreatments(start: Long, end: Long): List<BaseElement> {
        val result = LinkedList<BaseElement>()
        persistenceLayer.getBolusesFromTimeToTime(start, end, true)
            .forEach { bolus ->
                result.add(BolusElement(bolus, dateUtil))
            }
        persistenceLayer.getCarbsFromTimeToTimeExpanded(start, end, true)
            .forEach { carb ->
                profileFunction.getProfile(carb.timestamp)?.let { profile ->
                    if (carb.amount > 0.0)
                        result.add(WizardElement(carb, dateUtil, profile.iCfg))
                }
            }
        return result
    }

    /**
     * The notes the user wrote between [start] and [end], one Tidepool note each (#2834).
     *
     * The sources are read one hour wider than the window, so a note just outside it still counts when
     * [pickNotes] looks for copies of the same note.
     */
    private suspend fun getNotes(start: Long, end: Long): List<NoteElement> {
        val from = start - NOTE_COPY_WINDOW
        val to = end + NOTE_COPY_WINDOW
        val bolusNotes = persistenceLayer.getBolusesFromTimeToTime(from, to, true)
            .mapNotNull { bolus -> bolus.notes?.takeIf { it.isNotBlank() }?.let { NoteCandidate(bolus.timestamp, it, "bolus") } }
        // Not expanded: an extended carbs entry is split into many, and every part carries the same note
        val carbsNotes = persistenceLayer.getCarbsFromTimeNotExpanded(from, true)
            .filter { it.timestamp <= to }
            .mapNotNull { carbs -> carbs.notes?.takeIf { it.isNotBlank() }?.let { NoteCandidate(carbs.timestamp, it, "carbs") } }
        // Not every event note is one the user wrote. AAPS creates announcements (for example from pump errors)
        // and, on every start, a note "AAPS started - <phone>". These are found by their start text, the way
        // the careportal "Remove AAPS started entries" does it; the English one covers notes synced in from
        // a phone in another language.
        val appStartTexts = listOf(rh.gs(CoreUiStrings.androidaps_start), APP_START_NOTE_ENGLISH)
        val eventNotes = persistenceLayer.getTherapyEventDataFromToTime(from, to)
            .filter { it.type != TE.Type.ANNOUNCEMENT }
            .filterNot { event -> appStartTexts.any { event.note?.startsWith(it) == true } }
            .mapNotNull { event -> event.note?.takeIf { it.isNotBlank() }?.let { NoteCandidate(event.timestamp, it, "event") } }
        val selection = pickNotes(bolusNotes, carbsNotes, eventNotes)
            .filter { it.timestamp in start..end }
            .map { NoteElement(it.timestamp, it.text, it.source, dateUtil) }
        if (selection.isNotEmpty())
            tidepoolRepository.addLog("${selection.size} notes selected for upload")
        return selection
    }

    private suspend fun getBloodTests(start: Long, end: Long): List<BloodGlucoseElement> {
        val readings = persistenceLayer.getTherapyEventDataFromToTime(start, end)
        val selection = BloodGlucoseElement.fromCareportalEvents(readings, dateUtil, profileUtil)
        if (selection.isNotEmpty())
            tidepoolRepository.addLog("${selection.size} BGs selected for upload")
        return selection

    }

    private suspend fun getBgReadings(start: Long, end: Long): List<SensorGlucoseElement> {
        val readings = persistenceLayer.getBgReadingsDataFromTimeToTime(start, end, true)
        val selection = SensorGlucoseElement.fromBgReadings(readings, dateUtil)
        if (selection.isNotEmpty())
            tidepoolRepository.addLog("${selection.size} CGMs selected for upload")
        return selection
    }

    private val basalSegmentFallbackStep = T.mins(1).msecs()

    private fun secondsFromMidnight(timestamp: Long): Int {
        val localDateTime = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        return localDateTime.hour * 3600 + localDateTime.minute * 60 + localDateTime.second
    }

    /**
     * Wall-clock time of the next basal-schedule rate change strictly after [timestamp] (DST aware), or null if none.
     * Returns null when the computed boundary would not advance past [timestamp] (e.g. an ambiguous DST fall-back hour);
     * the caller's fallback step then keeps the walk progressing.
     */
    private fun nextBasalBlockBoundary(timestamp: Long, profile: Profile): Long? {
        val seconds = secondsFromMidnight(timestamp)
        val nextSeconds = profile.getBasalValues().map { it.timeAsSeconds }.filter { it > seconds }.minOrNull() ?: 86_400
        val zone = TimeZoneContext.System.currentTimeZone()
        val date = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(zone).date
        val boundary =
            if (nextSeconds >= 86_400) date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
            else LocalDateTime(date, LocalTime(nextSeconds / 3600, nextSeconds % 3600 / 60, nextSeconds % 60)).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
        return boundary.toEpochMilliseconds().takeIf { it > timestamp }
    }

    private fun isSuspend(tbr: TB): Boolean =
        tbr.type == TB.Type.PUMP_SUSPEND || tbr.type == TB.Type.EMULATED_PUMP_SUSPEND

    // A scheduled (no-TBR) gap enclosing [start] reaches back at most to the previous profile block, and the
    // profile always has a 00:00 block, so ~1 day bounds it (26h leaves margin for a DST fall-back day). A
    // temp basal straddling [start] reaches back to its own start, handled separately via the TBR look-back.
    private val basalBlockLookBack = T.hours(26).msecs()
    private val basalTbrLookBack = T.days(2).msecs()

    /**
     * Builds a continuous, non-overlapping basal timeline for [start]..[end]:
     *  - intervals with an active temporary basal -> `automated` (or `suspend` for pump suspends)
     *  - intervals without a temporary basal      -> `scheduled` (the profile/baseline basal line)
     *
     * Segments are split where the profile (scheduled) rate changes or the active profile switches,
     * so each record carries a single correct rate. Tidepool renders the basal graph from these
     * events, so without the `scheduled` segments the profile basal line would not be visible.
     *
     * **Chunk invariance (idempotency).** Tidepool deduplicates `basal` records by their start time, so a
     * segment's emitted start must depend only on the data, never on the upload window edges. The walk is
     * therefore anchored on the real boundary that encloses [start] (the active temp basal's start, else the
     * previous profile block) and every segment whose end is still <= [start] is dropped: the first emitted
     * segment begins byte-identically to how the previous chunk rendered that same interval. The last segment
     * is still clamped to [end] (we never emit past `now-3h`); the next chunk re-emits it in full from the
     * same anchored start, so Tidepool replaces the clamped copy instead of orphaning it. Consequence:
     * `get(t0,t1)` followed by `get(t1,t2)` leaves the same server state as `get(t0,t2)`.
     */
    private suspend fun getBasals(start: Long, end: Long): List<BasalElement> {
        if (end <= start) return emptyList()
        // Include TBRs that started before the window but may still be active in it (covers the longest TBR).
        val tbrs = persistenceLayer
            .getTemporaryBasalsStartingFromTimeToTime(max(0L, start - basalTbrLookBack), end, true)
            .sortedBy { it.timestamp }
        // Anchor the walk on the boundary that encloses [start]: a temp basal straddling it reaches back to
        // its own start; a scheduled gap only to the previous profile block (<= basalBlockLookBack). The walk
        // itself resolves the exact boundary from here, so this only has to be an early-enough lower bound.
        val activeAtStart = tbrs.lastOrNull { start >= it.timestamp && start < it.timestamp + it.duration }
        val anchor = max(0L, min(start - basalBlockLookBack, activeAtStart?.timestamp ?: Long.MAX_VALUE))
        val tbrList = tbrs.filter { it.timestamp + it.duration > anchor }
        val profileSwitchStarts = persistenceLayer
            .getEffectiveProfileSwitchesFromTimeToTime(anchor, end, true)
            .map { it.timestamp }
            .filter { it in (anchor + 1) until end }
            .sorted()
        // Split at running-mode changes so a single segment never spans an open<->closed loop transition;
        // the delivery type of a no-TBR (profile-rate) interval depends on whether the loop was closed there.
        val runningModeStarts = persistenceLayer
            .getRunningModesFromTimeToTime(anchor, end, true)
            .map { it.timestamp }
            .filter { it in (anchor + 1) until end }
            .sorted()

        val results = LinkedList<BasalElement>()
        var cursor = anchor
        while (cursor < end) {
            val profile = profileFunction.getProfile(cursor)
            // Latest-starting TBR active at cursor wins (a newer TBR supersedes an overlapping older one).
            val activeTbr = tbrList.lastOrNull { cursor >= it.timestamp && cursor < it.timestamp + it.duration }
            val nextTbrStart = tbrList.firstOrNull { it.timestamp > cursor }?.timestamp ?: end

            var boundary = if (activeTbr != null) min(activeTbr.timestamp + activeTbr.duration, nextTbrStart) else nextTbrStart
            profileSwitchStarts.firstOrNull { it > cursor }?.let { boundary = min(boundary, it) }
            runningModeStarts.firstOrNull { it > cursor }?.let { boundary = min(boundary, it) }
            // The rate follows the profile only for scheduled gaps and percentage temp basals.
            if (profile != null && (activeTbr == null || (!isSuspend(activeTbr) && !activeTbr.isAbsolute)))
                nextBasalBlockBoundary(cursor, profile)?.let { boundary = min(boundary, it) }

            if (boundary <= cursor) boundary = min(cursor + basalSegmentFallbackStep, end)
            if (boundary <= cursor) break
            val duration = boundary - cursor

            // Skip the pre-window part of the anchored walk; only emit segments that reach into [start, end).
            if (boundary > start) when {
                activeTbr != null && isSuspend(activeTbr)        ->
                    results.add(BasalElement.pumpSuspend(cursor, duration, activeTbr.timestamp, dateUtil))

                activeTbr != null && profile != null             ->
                    results.add(BasalElement.automated(cursor, duration, activeTbr.convertedToAbsolute(cursor, profile), activeTbr.timestamp, dateUtil))

                activeTbr != null && activeTbr.isAbsolute        ->
                    results.add(BasalElement.automated(cursor, duration, activeTbr.rate, activeTbr.timestamp, dateUtil))

                activeTbr == null && profile != null             -> {
                    val rate = profile.getBasalTimeFromMidnight(secondsFromMidnight(cursor))
                    // While the loop is closed/LGS the profile-rate gap is still automated delivery; emit it as
                    // `automated` so the closed-loop session stays one band (avoids per-cycle M/A markers in Tidepool).
                    if (persistenceLayer.getRunningModeActiveAt(cursor).mode.isClosedLoopOrLgs())
                        results.add(BasalElement.loopBaseline(cursor, duration, rate, dateUtil))
                    else
                        results.add(BasalElement.scheduled(cursor, duration, rate, dateUtil))
                }
                // no profile (and not an absolute temp) -> nothing reliable to emit for this interval
            }
            cursor = boundary
        }

        if (results.isNotEmpty())
            tidepoolRepository.addLog("${results.size} basal records selected for upload")
        return results
    }

    private fun newInstanceOrNull(ps: EPS): ProfileElement? = try {
        ProfileElement(ps, activePlugin.activePump.serialNumber(), dateUtil, profileUtil)
    } catch (_: Throwable) {
        null
    }

    private suspend fun getProfiles(start: Long, end: Long): List<ProfileElement> {
        val pss = persistenceLayer.getEffectiveProfileSwitchesFromTimeToTime(start, end, true)
        val selection = LinkedList<ProfileElement>()
        for (ps in pss) {
            newInstanceOrNull(ps)?.let {
                selection.add(it)
            }
        }
        if (selection.isNotEmpty())
            tidepoolRepository.addLog("${selection.size} ProfileSwitches selected for upload")
        return selection
    }

}