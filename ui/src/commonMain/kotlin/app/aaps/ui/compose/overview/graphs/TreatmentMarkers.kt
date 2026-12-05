package app.aaps.ui.compose.overview.graphs

import app.aaps.core.data.ui.MarkerSizeClasses
import app.aaps.core.data.ui.MarkerTier
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BolusGraphPoint
import app.aaps.core.interfaces.overview.graph.BolusType
import app.aaps.core.interfaces.overview.graph.CalibrationGraphPoint
import app.aaps.core.interfaces.overview.graph.CarbsGraphPoint
import app.aaps.core.interfaces.overview.graph.TherapyEventGraphPoint
import app.aaps.core.interfaces.overview.graph.TherapyEventType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Placement of the treatment markers drawn inside the BG graph. Pure functions, no Compose and no
 * Vico, so they can be tested on every platform.
 *
 * A marker sits at the glucose value of the moment it happened: insulin above the reading, pointing
 * down at it, and carbs below it, pointing up, with a small space between them: a meal entered with
 * its bolus reads as one marker whose tips meet at the curve, but the two halves stay apart instead
 * of merging into a block. The marker is drawn
 * over the curve and hides the one reading it sits on — under the curve the carbs half was covered
 * by the reading dots instead.
 */

/** Max gap to the nearest reading for a marker to be placed on the curve. Three reading intervals. */
internal const val MARKER_MAX_READING_GAP_MS = 15 * 60_000L

/** A bolus and a carbs entry this close apart are one meal and are drawn at the same height. */
internal const val MARKER_PAIR_MS = 5 * 60_000L

/**
 * One treatment marker. [x] is minutes from minTimestamp, [y] is in the BG axis' units. [amount] is
 * the insulin in U or the carbs in g, shown as the marker's label.
 */
data class TreatmentMarker(val x: Double, val y: Double, val tier: MarkerTier, val amount: Double)

/**
 * One measured glucose value (a calibration or a BG check). [x] is minutes from minTimestamp, [y] is
 * where it is drawn, kept inside the axis. [value] is the measured value as entered, for its label,
 * in the user's units. [sensorY] is the sensor curve at the same moment, for the line that shows how
 * far the sensor is off; null in a sensor gap, where there is no curve to compare with.
 */
data class MeasuredMarker(val x: Double, val y: Double, val value: Double, val sensorY: Double?)

/** The markers of one rebuild, split by kind because each kind has its own shape and color. */
data class TreatmentMarkers(
    val insulin: List<TreatmentMarker>,
    val carbs: List<TreatmentMarker>,
    val calibrations: List<MeasuredMarker>,
    /** SMBs, on the axis floor. Sized against the largest SMB, not against the manual boluses. */
    val smb: List<TreatmentMarker>
)

/** The step of the carbs absorption calculation, one failover point per step at most. */
internal const val COB_FAILOVER_STEP_MS = 5 * 60_000L

/**
 * The stretches in which carbs absorption fell back to the minimum rate, as x ranges in minutes from
 * [minTimestamp], for the dots the treatment belt draws along its bottom edge, see [cobFailoverDotXs].
 *
 * Each point stands for one calculation step, so it covers half a step on each side, and points no
 * more than one and a half steps apart join into one stretch: a missed step does not split it, a
 * real pause does. [timestamps] do not have to be sorted.
 */
internal fun cobFailoverStretches(timestamps: List<Long>, minTimestamp: Long): List<ClosedFloatingPointRange<Double>> {
    if (timestamps.isEmpty()) return emptyList()
    val half = COB_FAILOVER_STEP_MS / 2
    // Exact minutes, not timestampToX: that rounds down to a whole minute and would lose the half step
    fun x(timestamp: Long): Double = (timestamp - minTimestamp) / 60_000.0
    val stretches = mutableListOf<ClosedFloatingPointRange<Double>>()
    val sorted = timestamps.sorted()
    var start = sorted.first()
    var last = start
    for (timestamp in sorted.drop(1)) {
        if (timestamp - last > COB_FAILOVER_STEP_MS + half) {
            stretches += x(start - half)..x(last + half)
            start = timestamp
        }
        last = timestamp
    }
    stretches += x(start - half)..x(last + half)
    return stretches
}

/**
 * Where the dots of one COB failover stretch go, as x on the canvas. [start] and [end] are the
 * stretch on the canvas, [pitch] is the space from one dot centre to the next.
 *
 * The dots keep the same space on the screen at every zoom. One dot per failover point ran together
 * into a line when the graph was zoomed out. The row is centred in the stretch and starts from the
 * stretch, not from the edge of the screen, so the dots move with the graph when it scrolls. A
 * stretch shorter than [pitch] still gets one dot, in its middle: zoomed out, one guessed step is
 * narrower than a dot. Only the dots with their centre in [visibleLeft]..[visibleRight] are returned.
 */
internal fun cobFailoverDotXs(start: Float, end: Float, pitch: Float, visibleLeft: Float, visibleRight: Float): List<Float> {
    if (end < start || pitch <= 0f) return emptyList()
    val length = end - start
    val count = floor(length / pitch).toInt() + 1
    val first = start + (length - (count - 1) * pitch) / 2
    // Only the dots on screen: zoomed in, a long stretch has far more dots than the screen shows
    val firstVisible = ceil((visibleLeft - first) / pitch).toInt().coerceAtLeast(0)
    val lastVisible = floor((visibleRight - first) / pitch).toInt().coerceAtMost(count - 1)
    return (firstVisible..lastVisible).map { first + it * pitch }
}

/**
 * Every measured glucose value in the loaded range, as (timestamp, value in the user's units):
 * the finger value of a calibration pair, and the BG checks that carry a value (a meter value
 * entered here, or the same thing arriving from Nightscout). These are drawn at their own value
 * inside the BG graph, so they also widen the Y axis like a reading does.
 */
internal fun measuredGlucosePoints(
    calibrations: List<CalibrationGraphPoint>,
    therapyEvents: List<TherapyEventGraphPoint>
): List<Pair<Long, Double>> =
    calibrations
        .filter { it.isValid }
        .map { it.timestamp to it.fingerstickUserUnits } +
        therapyEvents
            .filter { it.eventType == TherapyEventType.MBG || it.eventType == TherapyEventType.FINGER_STICK }
            .mapNotNull { event -> event.glucoseUserUnits?.let { event.timestamp to it } }

/**
 * Glucose at [timestamp], interpolated between the readings on each side of it.
 *
 * Returns null when the nearest reading is further away than [MARKER_MAX_READING_GAP_MS] — in a
 * sensor gap there is no honest height for a marker, so the caller falls back to the bottom of the
 * graph instead of inventing a value. [readings] does not have to be sorted.
 */
internal fun interpolatedBgAt(timestamp: Long, readings: List<BgDataPoint>): Double? =
    interpolatedBgAtSorted(timestamp, readings.sortedBy { it.timestamp })

/** [interpolatedBgAt] for [sorted] readings, so a caller with many treatments sorts only once. */
private fun interpolatedBgAtSorted(timestamp: Long, sorted: List<BgDataPoint>): Double? {
    if (sorted.isEmpty()) return null
    val before = sorted.lastOrNull { it.timestamp <= timestamp }
    val after = sorted.firstOrNull { it.timestamp >= timestamp }
    val gapBefore = before?.let { timestamp - it.timestamp } ?: Long.MAX_VALUE
    val gapAfter = after?.let { it.timestamp - timestamp } ?: Long.MAX_VALUE
    if (minOf(gapBefore, gapAfter) > MARKER_MAX_READING_GAP_MS) return null
    return when {
        before == null                      -> after?.value
        after == null                       -> before.value
        after.timestamp == before.timestamp -> before.value
        // A long sensor gap around the treatment: interpolating across it would draw a marker at a
        // height nobody measured. Use the side that is close instead.
        gapBefore > MARKER_MAX_READING_GAP_MS ||
            gapAfter > MARKER_MAX_READING_GAP_MS -> if (gapBefore <= gapAfter) before.value else after.value

        else                                -> {
            val span = (after.timestamp - before.timestamp).toDouble()
            before.value + (after.value - before.value) * ((timestamp - before.timestamp) / span)
        }
    }
}

/**
 * Size tier of [amount] against the largest marker of the same kind in the loaded range, in thirds.
 *
 * Measured from zero, not from the smallest amount: 0.20 U and 0.25 U are the same dose to a
 * reader, and splitting the span between them would draw one as the smallest marker and the other
 * as the largest. Against the biggest dose of the day both come out the same size, and a 1 U
 * correction next to a 10 U meal bolus still reads as small.
 *
 * The same rule the phone sends to the watch, see [MarkerSizeClasses.ofMax].
 *
 * Taken from the whole loaded range, not from the visible window: a marker that changes size while
 * the graph is scrolled looks like a glitch.
 */
internal fun tierOf(amount: Double, amounts: List<Double>): MarkerTier = tierOf(amount, amounts.maxOrNull())

/** [tierOf] against a largest amount that is already known. [max] null or not positive gives the middle size. */
internal fun tierOf(amount: Double, max: Double?): MarkerTier = MarkerSizeClasses.ofMax(max)?.of(amount) ?: MarkerTier.MEDIUM

/**
 * Builds the markers for the BG graph.
 *
 * A manual bolus sits [gap] above the reading and carbs the same distance below it, both pointing
 * at it, so a meal with its bolus is one marker with a thin seam at the reading. An SMB is in
 * [TreatmentMarkers.smb] on the axis floor [minY], drawn as a small triangle pointing up, as on the
 * zero line of the IOB graph: an SMB every few minutes on the curve would hide the readings. Calibrations and BG checks are drawn at
 * their own measured value, which is the information they carry, with no interpolation.
 *
 * @param readings the series the curve is drawn from, used for the height of a marker
 * @param gap half the space between the two halves of a meal, in the axis' units
 * @param fallbackY height for a marker with no reading near it
 */
fun treatmentMarkers(
    boluses: List<BolusGraphPoint>,
    carbs: List<CarbsGraphPoint>,
    calibrations: List<CalibrationGraphPoint>,
    therapyEvents: List<TherapyEventGraphPoint>,
    readings: List<BgDataPoint>,
    minTimestamp: Long,
    minX: Double,
    maxX: Double,
    minY: Double,
    maxY: Double,
    gap: Double,
    fallbackY: Double
): TreatmentMarkers {
    val validBoluses = boluses.filter { it.isValid && it.bolusType == BolusType.NORMAL }
    val validCarbs = carbs.filter { it.isValid }
    val bolusTimes = validBoluses.map { it.timestamp }
    val carbsTimes = validCarbs.map { it.timestamp }
    val bolusAmounts = validBoluses.map { it.amount }
    val carbsAmounts = validCarbs.map { it.amount }
    val sortedReadings = readings.sortedBy { it.timestamp }

    /**
     * Height of the pair a treatment belongs to. Both halves of one meal are drawn at the height of
     * the earlier entry, so they line up into a clean diamond instead of a sheared one.
     */
    fun pairedY(timestamp: Long, partners: List<Long>): Double {
        val partner = partners
            .filter { abs(it - timestamp) <= MARKER_PAIR_MS }
            .minByOrNull { abs(it - timestamp) }
        val anchor = if (partner != null && partner < timestamp) partner else timestamp
        return interpolatedBgAtSorted(anchor, sortedReadings) ?: fallbackY
    }

    fun inRange(x: Double) = x in minX..maxX

    val insulin = validBoluses.mapNotNull { bolus ->
        val x = timestampToX(bolus.timestamp, minTimestamp)
        if (!inRange(x)) return@mapNotNull null
        TreatmentMarker(
            x = x,
            y = (pairedY(bolus.timestamp, carbsTimes) + gap).coerceIn(minY, maxY),
            tier = tierOf(bolus.amount, bolusAmounts),
            amount = bolus.amount
        )
    }
    val carbsMarkers = validCarbs.mapNotNull { entry ->
        val x = timestampToX(entry.timestamp, minTimestamp)
        if (!inRange(x)) return@mapNotNull null
        TreatmentMarker(
            x = x,
            y = (pairedY(entry.timestamp, bolusTimes) - gap).coerceIn(minY, maxY),
            tier = tierOf(entry.amount, carbsAmounts),
            amount = entry.amount
        )
    }

    // Sized against the largest SMB of the loaded range, the same as on the IOB graph
    val validSmbs = boluses.filter { it.isValid && it.bolusType == BolusType.SMB }
    val smbAmounts = validSmbs.map { it.amount }
    val smbMarkers = validSmbs.mapNotNull { smb ->
        val x = timestampToX(smb.timestamp, minTimestamp)
        if (!inRange(x)) return@mapNotNull null
        TreatmentMarker(
            x = x,
            y = minY,
            tier = tierOf(smb.amount, smbAmounts),
            amount = smb.amount
        )
    }

    val calibrationPoints = measuredGlucosePoints(calibrations, therapyEvents).mapNotNull { (timestamp, value) ->
        val x = timestampToX(timestamp, minTimestamp)
        if (!inRange(x)) return@mapNotNull null
        MeasuredMarker(
            x = x,
            y = value.coerceIn(minY, maxY),
            value = value,
            sensorY = interpolatedBgAtSorted(timestamp, sortedReadings)?.coerceIn(minY, maxY)
        )
    }

    // Sorted by x: Vico needs every series in ascending x order
    return TreatmentMarkers(
        insulin = insulin.sortedBy { it.x },
        carbs = carbsMarkers.sortedBy { it.x },
        calibrations = calibrationPoints.sortedBy { it.x },
        smb = smbMarkers.sortedBy { it.x }
    )
}
