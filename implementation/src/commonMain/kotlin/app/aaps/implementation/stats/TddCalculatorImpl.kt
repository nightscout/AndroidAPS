package app.aaps.implementation.stats

import androidx.collection.LongSparseArray
import app.aaps.core.data.aps.AverageTDD
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TDD
import app.aaps.core.data.model.latestRunningAt
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.objects.extensions.convertedToAbsolute
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.math.min
import kotlin.time.Instant

/**
 * Implementation of Total Daily Dose (TDD) calculator for insulin usage statistics.
 *
 * This class calculates comprehensive insulin usage statistics including basal insulin,
 * bolus insulin (including extended boluses), and carbohydrate intake over specified
 * time periods. It supports caching of calculated values for performance optimization.
 *
 * Key features:
 * - Calculates TDD for multiple days (typically 7 or 30 days)
 * - Supports partial day calculations (e.g., "today so far")
 * - Caches calculated daily totals in the database
 * - Handles daylight saving time transitions correctly
 * - Accounts for temporary basal rates (TBR)
 * - Includes extended boluses (if not faked by pump)
 *
 * The calculator operates in 5-minute intervals to accurately capture basal rates
 * and temporary basal adjustments. It retrieves boluses and carbs directly from
 * the database, while calculating actual basal delivery from profiles and TBR data.
 *
 * Calculation methodology:
 * 1. Retrieve cached TDD values for requested days
 * 2. Calculate missing days using 5-minute interval sampling
 * 3. For each interval: get active profile, TBR, and extended bolus
 * 4. Sum all insulin delivery and carbs
 * 5. Cache results marked as PumpModelId.CACHE
 *
 * Missing data handling:
 * - If allowMissingDays=false and any day cannot be calculated, returns null
 * - If allowMissingDays=true, returns partial results
 * - Missing profile data causes day calculation to fail (unless allowMissingData=true)
 *
 * @property aapsLogger Logger for debug output
 * @property activePlugin Access to active pump for extended bolus handling
 * @property profileFunction Access to insulin profiles for basal rate calculation
 * @property dateUtil Date/time utilities
 * @property processedTbrEbData Temporary basals, including extended boluses of pumps that fake them
 * @property persistenceLayer Database access for boluses, carbs, and cached TDD
 *
 * @see TddCalculator
 * @see app.aaps.core.data.model.TDD
 * @see app.aaps.core.data.aps.AverageTDD
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class TddCalculatorImpl(
    private val aapsLogger: AAPSLogger,
    private val activePlugin: ActivePlugin,
    private val profileFunction: ProfileFunction,
    private val dateUtil: DateUtil,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val persistenceLayer: PersistenceLayer
) : TddCalculator {

    override suspend fun calculate(days: Long, allowMissingDays: Boolean): LongSparseArray<TDD>? =
        calculate(dateUtil.now(), days, allowMissingDays)

    override suspend fun calculate(timestamp: Long, days: Long, allowMissingDays: Boolean): LongSparseArray<TDD>? {
        val firstDay = MidnightTime.daysBack(timestamp, days, SystemTimeZone.current())
        var startTime = firstDay
        val endTime = addDaysInLocalZone(startTime, days)

        val result = LongSparseArray<TDD>()
        // Try to load cached values
        while (startTime < endTime) {
            persistenceLayer.getCalculatedTotalDailyDose(startTime)?.let { result.put(startTime, it) } ?: break
            startTime = MidnightTime.before(startTime + T.hours(27).msecs(), SystemTimeZone.current()) // be sure we find correct midnight during DST change
        }
        val cachedDays = result.size()

        if (endTime > startTime) {
            var midnight = startTime
            while (midnight < endTime) {
                val tdd = calculateInterval(midnight, midnight + T.hours(24).msecs(), allowMissingData = false)
                aapsLogger.debug(LTag.APS, "Calculated TotalDailyDose for ${dateUtil.dateString(midnight)} $tdd")
                if (tdd != null) result.put(midnight, tdd)
                midnight = MidnightTime.before(midnight + T.hours(27).msecs(), SystemTimeZone.current()) // be sure we find correct midnight
            }
        }
        // One line per call. The loop asks for 1 and 7 days on every run, and a line per cached day
        // (with the whole row) was about 25 lines per BG.
        aapsLogger.debug(LTag.APS, "TotalDailyDose from ${dateUtil.dateString(firstDay)} to ${dateUtil.dateString(endTime)}: $cachedDays of $days days cached, ${result.size() - cachedDays} calculated")
        // Decide whether the result is usable *before* writing any of it. This used to cache first and
        // judge afterwards, so a run that found 3 of 7 days stored all 3 and then returned null - the
        // caller correctly threw the answer away and the database kept it.
        //
        // That is how a full sync produced wrong totals. Treatments arrive in chunks, oldest first.
        // The first chunk invalidates the cache and then runs the calculation, the loop asks for
        // `calculate(7, allowMissingDays = false)`, and the days it can see are built from the one
        // chunk that has landed. Those rows outlive the mistake, because invalidation only ever
        // deletes forward from a changed record and no later chunk reaches back that far. Only
        // "Recalculate" in the statistics screen cleared them.
        //
        // Days genuinely without data are not the issue: `calculateInterval` returns null for those
        // and they never enter `result`. The issue is a day computed from part of its data, which
        // looks identical to a complete one from here.
        if (result.size().toLong() != days && !allowMissingDays) return null
        for (i in 0 until result.size()) {
            val tdd = result.valueAt(i)
            if (tdd.ids.pumpType != PumpModelId.CACHE) {
                tdd.ids.pumpType = PumpModelId.CACHE
                persistenceLayer.insertOrUpdateCachedTotalDailyDose(tdd)
            }
        }
        return result
    }

    override suspend fun calculateToday(): TDD? {
        val startTime = MidnightTime.before(dateUtil.now(), SystemTimeZone.current())
        val endTime = dateUtil.now()
        return calculateInterval(startTime, endTime, allowMissingData = true)
    }

    override suspend fun calculateDaily(startHours: Long, endHours: Long): TDD? =
        calculateDaily(dateUtil.now(), startHours, endHours)

    override suspend fun calculateDaily(timestamp: Long, startHours: Long, endHours: Long): TDD? {
        // `require`, not `assert`: Android never ran these (the JVM disables assertions unless asked, and
        // ART ignores them outright) while Kotlin/Native always runs them, so keeping `assert` would mean a
        // crash on iOS and nothing on Android from the same call. Every caller today passes a negative
        // literal, so nothing changes - but a future caller that gets the window backwards would otherwise
        // get a silently wrong daily insulin total instead of being told.
        require(startHours < 0) { "startHours must be negative, was $startHours" }
        require(endHours <= 0) { "endHours must not be positive, was $endHours" }
        val startTime = timestamp + T.hours(hour = startHours).msecs()
        val endTime = timestamp + T.hours(hour = endHours).msecs()
        return calculateInterval(startTime, endTime, allowMissingData = false)
    }

    override suspend fun calculateInterval(startTime: Long, endTime: Long, allowMissingData: Boolean): TDD? =
        sumInterval(startTime, endTime, allowMissingData)?.takeIf { it.hasData }?.tdd

    override suspend fun calculateIntervalWithCachedDays(startTime: Long, endTime: Long, allowMissingData: Boolean): TDD? {
        if (startTime >= endTime) return calculateInterval(startTime, endTime, allowMissingData)
        val result = TDD(timestamp = startTime - startTime % (5 * 60 * 1000))
        var hasData = false
        // Walk the interval day by day. A whole day that is stored is read with one query, everything else
        // (the part days at both ends, a day that is not stored) is summed in 5-minute steps as before.
        var segmentStart = startTime
        while (segmentStart < endTime) {
            val midnight = MidnightTime.before(segmentStart, SystemTimeZone.current())
            val nextMidnight = MidnightTime.before(midnight + T.hours(27).msecs(), SystemTimeZone.current()) // be sure we find correct midnight during DST change
            val segmentEnd = min(nextMidnight, endTime)
            // A stored day always covers 24 hours from its midnight (see `calculate`). On a DST change day,
            // which is 23 or 25 hours long, that is not the same as this day, so it is summed instead.
            val isWholeDay = segmentStart == midnight && segmentEnd == nextMidnight && nextMidnight - midnight == T.hours(24).msecs()
            val cached = if (isWholeDay) persistenceLayer.getCalculatedTotalDailyDose(midnight) else null
            val segment =
                if (cached != null) cached.also { hasData = true }
                else sumInterval(segmentStart, segmentEnd, allowMissingData)?.also { if (it.hasData) hasData = true }?.tdd ?: return null
            result.basalAmount += segment.basalAmount
            result.bolusAmount += segment.bolusAmount
            result.totalAmount += segment.totalAmount
            result.carbs += segment.carbs
            result.carbInsulin += segment.carbInsulin
            segmentStart = segmentEnd
        }
        return if (hasData) result else null
    }

    private class IntervalSum(val tdd: TDD, val hasData: Boolean)

    /**
     * Sums [startTime] to [endTime] in 5-minute steps.
     *
     * @return null if a step has no profile and [allowMissingData] is false
     */
    private suspend fun sumInterval(startTime: Long, endTime: Long, allowMissingData: Boolean): IntervalSum? {
        val startTimeAligned = startTime - startTime % (5 * 60 * 1000)
        val endTimeAligned = endTime - endTime % (5 * 60 * 1000)
        val tdd = TDD(timestamp = startTimeAligned)
        var tbrFound = false
        persistenceLayer.getBolusesFromTimeToTime(startTime, endTime, true)
            .filter { it.type != BS.Type.PRIMING }
            .forEach { t ->
                tdd.bolusAmount += t.amount
            }
        persistenceLayer.getCarbsFromTimeToTimeExpanded(startTime, endTime, true).forEach { t ->
            tdd.carbs += t.amount
            val profile = profileFunction.getProfile(t.timestamp)
            if (profile != null) {
                val ic = profile.getIc(t.timestamp)
                if (ic > 0) tdd.carbInsulin += t.amount / ic
            }
        }
        // Load the extended boluses of the whole interval once. This used to be one database query per
        // 5-minute step, and the status lights ask for the insulin used since the last cannula change:
        // 22 days of steps were about 6400 queries, run again on every pump status event.
        //
        // The two queries together give every extended bolus that can be active in the interval: all those
        // already running at the start, and every one that starts later. The lookup below then picks the
        // latest started one that is still running, as `getExtendedBolusActiveAt` does, also when two
        // valid extended boluses overlap.
        val extendedBoluses =
            if (activePlugin.activePump.isFakingTempsByExtendedBoluses) emptyList()
            else (persistenceLayer.getExtendedBolusesActiveAt(startTimeAligned) +
                persistenceLayer.getExtendedBolusesStartingFromTimeToTime(startTimeAligned, endTimeAligned, true))
                .distinctBy { it.id }
        // The temporary basals of the whole interval, also from one read. This was `getBasalData` per step:
        // its cache is cleared on every BG reload, so nearly every step was a database query, and dynamic
        // ISF alone sums 32 hours on every loop run. The same problem was fixed in 2021 (#882) and came
        // back when the steps moved to `getBasalData` to use its cache. The rate below uses the profile of
        // the step, where `getBasalData` could return a value cached with another caller's profile.
        val temporaryBasals = processedTbrEbData.getTempBasalsIncludingConvertedExtended(startTimeAligned, endTimeAligned)
        val calculationStep = T.mins(5).msecs()
        for (t in startTimeAligned until endTimeAligned step calculationStep) {

            val profile = profileFunction.getProfile(t) ?: if (allowMissingData) continue else return null
            val tbr = temporaryBasals.at(t)
            if (tbr != null) tbrFound = true
            val absoluteRate = tbr?.convertedToAbsolute(t, profile) ?: profile.getBasal(t)
            tdd.basalAmount += absoluteRate / 60.0 * 5.0

            val eb = extendedBoluses.latestRunningAt(t) { it.duration }
            val absoluteEbRate = eb?.rate ?: 0.0
            tdd.bolusAmount += absoluteEbRate / 60.0 * 5.0
        }
        tdd.totalAmount = tdd.bolusAmount + tdd.basalAmount
        return IntervalSum(tdd, hasData = tdd.bolusAmount > 0 || tdd.basalAmount > 0 || tbrFound)
    }

    override fun averageTDD(tdds: LongSparseArray<TDD>?): AverageTDD? {
        val totalTdd = TDD(timestamp = dateUtil.now())
        tdds ?: return null
        if (tdds.size() == 0) return null
        var hasCarbs = true
        for (i in 0 until tdds.size()) {
            val tdd = tdds.valueAt(i)
            totalTdd.basalAmount += tdd.basalAmount
            totalTdd.bolusAmount += tdd.bolusAmount
            totalTdd.totalAmount += tdd.totalAmount
            totalTdd.carbs += tdd.carbs
            totalTdd.carbInsulin += tdd.carbInsulin
            if (tdd.carbs == 0.0) hasCarbs = false
        }
        totalTdd.basalAmount /= tdds.size().toDouble()
        totalTdd.bolusAmount /= tdds.size().toDouble()
        totalTdd.totalAmount /= tdds.size().toDouble()
        totalTdd.carbs /= tdds.size().toDouble()
        totalTdd.carbInsulin /= tdds.size().toDouble()
        return AverageTDD(data = totalTdd, allDaysHaveCarbs = hasCarbs)
    }
}

/**
 * Moves [startMs] on by [days] **calendar** days in [zone], not by `days * 24h`.
 *
 * The difference only shows on a day that a DST change makes 23 or 25 hours long, and it is the same
 * care the `+ 27h` midnight steps in [TddCalculatorImpl] take: a window that ends an hour off would
 * take a day of boluses in or leave one out, and a TDD is what dynamic ISF dosing is scaled from.
 *
 * Replaced `java.time`'s `Instant.ofEpochMilli(startMs).atZone(zone).plusDays(days)`, which cannot be
 * used outside the JVM. `TddCalculatorImplTest` pins the two against each other.
 */
internal fun addDaysInLocalZone(startMs: Long, days: Long, zone: TimeZone = SystemTimeZone.current()): Long =
    Instant.fromEpochMilliseconds(startMs).plus(days, DateTimeUnit.DAY, zone).toEpochMilliseconds()
