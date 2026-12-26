package app.aaps.ui.compose.overview.graphs

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.ui.MarkerTier
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.ui.compose.AapsTheme
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.CartesianMeasuringContext
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.VicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.common.DashedShape
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Shared utilities for Vico graphs in AAPS.
 *
 * CRITICAL: All graphs MUST use the same x-coordinate system to ensure proper alignment.
 * This uses whole minutes from minTimestamp to avoid label repetition and precision errors.
 *
 * **Graph Alignment (3 pillars):**
 * All graphs MUST have identical x-axis configuration for pixel-based scroll/zoom sync:
 * 1. `rangeProvider = CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = maxX)` — same X range
 * 2. `getXStep = { _, _, _ -> 1.0 }` — same xStep (1 minute per unit)
 * 3. Normalizer line ([createNormalizerLine] + [NORMALIZER_X]/[NORMALIZER_Y] dummy series) —
 *    ensures identical maxPointSize across all charts → same xSpacing and unscalable padding
 *
 * **Scroll/Zoom Synchronization:**
 * - BG graph (primary): scrollEnabled = true, zoomEnabled = true
 * - Secondary graphs: scrollEnabled = false, zoomEnabled = false. A sideways drag on them scrolls
 *   the BG graph instead ([BgScrollForwarder]), and they follow it like for a drag on BG.
 * - Pixel-based sync: snapshotFlow { bgScrollState.value to bgZoomState.value }
 * - See OverviewGraphsSection for full implementation
 *
 * **Point Connectors:**
 * - Adaptive step graphs (COB): Use `AdaptiveStep` - steps for steep angles (>45°), lines for gradual
 * - Fixed step graphs (IOB, AbsIOB): Use `Square` PointConnector from core.graph.vico
 * - Smooth graphs (Activity, BGI, Ratio): Use default connector (no pointConnector parameter)
 */

/**
 * Convert timestamp to x-value (whole minutes from minTimestamp).
 *
 * CRITICAL: This is the standard x-coordinate calculation for ALL graphs.
 * - Uses whole minutes (not milliseconds or fractional hours)
 * - Prevents label repetition (Vico increments by 1)
 * - Avoids precision errors with decimals
 *
 * @param timestamp The data point timestamp in milliseconds
 * @param minTimestamp The reference timestamp (start of graph time range)
 * @return X-value in whole minutes from minTimestamp
 */
fun timestampToX(timestamp: Long, minTimestamp: Long): Double =
    ((timestamp - minTimestamp) / 60000).toDouble()

/**
 * True when the axis of [timeRange] is longer than a window of [windowMinutes], so the graph can scroll. When it
 * fits in the window, Vico's scroll limit (`maxValue`) stays 0.
 */
fun axisLongerThan(timeRange: Pair<Long, Long>, windowMinutes: Double): Boolean =
    timestampToX(timeRange.second, timeRange.first) > windowMinutes

/**
 * Creates a time formatter for X-axis labels showing hours (HH format).
 *
 * @param minTimestamp The reference timestamp for x-value calculation
 * @return CartesianValueFormatter that converts x-values back to time labels
 */
@Composable
fun rememberTimeFormatter(minTimestamp: Long): CartesianValueFormatter {
    val timeZone = SystemTimeZone.current()
    return remember(minTimestamp, timeZone) {
        CartesianValueFormatter { _, value, _ ->
            val timestamp = minTimestamp + (value * 60000).toLong()
            // Always 24 hour, as SimpleDateFormat("HH") was: on an axis a bare 12 hour label would
            // not say which half of the day it belongs to.
            graphTimeLabel(timestamp, timeZone)
        }
    }
}

/**
 * Creates an item placer for the X axis that shows labels at whole hours, and at half or quarter
 * hours when the graph is zoomed in far enough for them, see [ZoomAwareTimeItemPlacer].
 *
 * Calculates offset from minTimestamp to align labels with whole hours (e.g., 12:00, 13:00).
 *
 * @param minTimestamp The reference timestamp for calculating hour alignment
 */
@OptIn(ExperimentalTime::class)
@Composable
fun rememberBottomAxisItemPlacer(minTimestamp: Long): HorizontalAxis.ItemPlacer {
    val timeZone = SystemTimeZone.current()
    return remember(minTimestamp, timeZone) {
        val instant = Instant.fromEpochMilliseconds(minTimestamp)
        val localDateTime = instant.toLocalDateTime(timeZone)
        val minutesIntoHour = localDateTime.minute
        val offsetToNextHour = if (minutesIntoHour == 0) 0 else 60 - minutesIntoHour
        ZoomAwareTimeItemPlacer(offsetToNextHour)
    }
}

/** Steps the time labels can use, in minutes: whole hours, half hours and quarter hours. */
private val TIME_LABEL_STEPS = listOf(60, 30, 15)

/**
 * Least room from one time label to the next, so that labels such as "21:30" do not touch. In sp, so it
 * grows with the font size like the labels do.
 */
private val MIN_TIME_LABEL_SPACING = 56.sp

/**
 * The step of the time labels: the shortest of [TIME_LABEL_STEPS] that still leaves [minSpacingPx]
 * between two labels at [pxPerMinute]. Whole hours when even they are closer than that; then Vico
 * leaves out labels by itself, as before.
 */
internal fun timeLabelStep(pxPerMinute: Float, minSpacingPx: Float): Int =
    TIME_LABEL_STEPS.lastOrNull { it * pxPerMinute >= minSpacingPx } ?: TIME_LABEL_STEPS.first()

/**
 * The x values of the time labels every [step] minutes from [visibleStart] to [visibleEnd], with one
 * more on each side so a label does not pop in at the edge while scrolling, inside [minX]..[maxX].
 * [hourOffset] is the x of the first whole hour, so the labels fall on whole, half or quarter hours.
 */
internal fun timeLabelValues(visibleStart: Double, visibleEnd: Double, minX: Double, maxX: Double, hourOffset: Int, step: Int): List<Double> {
    val offset = hourOffset % step
    val first = floor((visibleStart - offset) / step) * step + offset
    return generateSequence(first) { it + step }
        .takeWhile { it <= visibleEnd + step }
        .filter { it in minX..maxX }
        .toList()
}

/**
 * Time labels at whole hours, as Vico's aligned placer drew them, and at half or quarter hours when
 * the graph is zoomed in. Zoomed in to an hour or two, whole hours alone left one label on the
 * whole axis, and nobody could tell when something happened. The hour lines follow the labels.
 */
private class ZoomAwareTimeItemPlacer(
    private val hourOffset: Int,
    private val hourly: HorizontalAxis.ItemPlacer = HorizontalAxis.ItemPlacer.aligned(spacing = { 60 }, offset = { hourOffset })
) : HorizontalAxis.ItemPlacer by hourly {

    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float
    ): List<Double> = with(context) {
        val pxPerMinute = (layerDimensions.xSpacing / ranges.xStep).toFloat()
        val step = timeLabelStep(pxPerMinute, with(density) { MIN_TIME_LABEL_SPACING.toPx() })
        if (step == TIME_LABEL_STEPS.first()) hourly.getLabelValues(context, visibleXRange, fullXRange, maxLabelWidth)
        else timeLabelValues(visibleXRange.start, visibleXRange.endInclusive, ranges.minX, ranges.maxX, hourOffset, step)
    }
}

/**
 * Default zoom level for graphs - shows 6 hours of data (360 minutes).
 */
const val DEFAULT_GRAPH_ZOOM_MINUTES = 360.0

/**
 * Maximum zoom-in level — never show fewer than this many minutes.
 * Prevents Vico's internal label/constraint math from overflowing at extreme zoom
 * (Compose `Constraints` can't represent the resulting data-label widths → crash).
 */
const val MIN_GRAPH_ZOOM_MINUTES = 30.0

/**
 * Grace period after the last user pan/zoom during which auto-scroll on new BG is suppressed,
 * so the viewport doesn't snap back while the user is examining the graph.
 */
const val INTERACTION_GRACE_MS = 60_000L

/**
 * Calls [onGesture] when the user scrolls or zooms the chart with a pointer: when a finger moves past the
 * touch slop or a second finger comes down, again when the gesture ends (so the [INTERACTION_GRACE_MS]
 * window counts from the last touch), and on a mouse wheel event.
 *
 * Taps do not count. Scroll or zoom changes made by code do not reach here, which is the point: the
 * "use scroll or zoom on BG chart" objective must only be completed by the user.
 *
 * Events are observed in the [PointerEventPass.Initial] pass and never consumed, so the chart still
 * gets every event.
 */
fun Modifier.onScrollOrZoomGesture(onGesture: () -> Unit): Modifier = pointerInput(onGesture) {
    awaitPointerEventScope {
        var downPosition: Offset? = null
        var moved = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            val start = downPosition
            when {
                event.type == PointerEventType.Scroll -> onGesture()

                pressed.isEmpty()                     -> {
                    if (moved) onGesture()
                    downPosition = null
                    moved = false
                }

                start == null                         -> downPosition = pressed.first().position

                !moved && (pressed.size > 1 || (pressed.first().position - start).getDistance() > viewConfiguration.touchSlop) -> {
                    moved = true
                    onGesture()
                }
            }
        }
    }
}

/**
 * Scrolls the BG graph for a sideways drag on a graph below it, see [scrollsBgGraph]. One for the
 * screen, shared by those graphs.
 *
 * The drag is not applied to the graph it is on. The graphs below BG follow BG's scroll on every
 * frame already, so scrolling BG moves all of them, the same as a drag on BG itself. Their own Vico
 * scroll stays off, for two reasons: graphs that each scroll themselves would have to be synced in
 * both directions and could pull against each other, and a chart that takes gestures must not get a
 * new range provider in the middle of one (see `MutableYRangeProvider` in BgGraphCompose), which
 * these graphs do whenever their axis changes.
 */
@Stable
class BgScrollForwarder internal constructor(private val scope: CoroutineScope, private val decay: DecayAnimationSpec<Float>) {

    /** The BG graph's scroll state. It is recreated by a viewport reset, so it is set on every composition. */
    internal var target: VicoScrollState? = null

    /**
     * Pixel deltas, applied one after the other. [VicoScrollState.scroll] suspends and a drag
     * delivers its moves faster than one scroll may take, so they wait in line instead of one
     * cancelling the other.
     */
    private val deltas = Channel<Float>(Channel.UNLIMITED)
    private var fling: Job? = null

    init {
        scope.launch {
            for (delta in deltas) target?.scroll(Scroll.Relative.pixels(delta))
        }
    }

    /** A finger move of [dragAmount] px. Moving the finger to the right shows earlier times, as on BG. */
    internal fun drag(dragAmount: Float) {
        deltas.trySend(-dragAmount)
    }

    /** Goes on after the lift with the finger's speed and slows down, the same fling as on BG. */
    internal fun fling(velocityX: Float) {
        stopFling()
        if (velocityX == 0f) return
        fling = scope.launch {
            var last = 0f
            AnimationState(initialValue = 0f, initialVelocity = velocityX).animateDecay(decay) {
                drag(value - last)
                last = value
            }
        }
    }

    /** Stops a fling, at any new touch on the graphs: also one on BG, whose own scroll it would fight. */
    internal fun stopFling() {
        fling?.cancel()
        fling = null
    }
}

/** The [BgScrollForwarder] of the screen, scrolling [bgScrollState]. */
@Composable
fun rememberBgScrollForwarder(bgScrollState: VicoScrollState): BgScrollForwarder {
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val forwarder = remember(scope, decay) { BgScrollForwarder(scope, decay) }
    SideEffect { forwarder.target = bgScrollState }
    return forwarder
}

/**
 * A sideways drag on this graph scrolls all graphs, through [forwarder]. Calls [onGesture] when the
 * drag starts and ends, like [onScrollOrZoomGesture] does on BG, so a new reading does not reset the
 * view in the middle of it.
 *
 * Only a drag that is clearly sideways is taken, so a vertical swipe still scrolls the page, and a
 * press that does not move still turns into the press and hold of [inspect]. While inspecting the
 * moves belong to the finger, not to the scroll.
 */
fun Modifier.scrollsBgGraph(forwarder: BgScrollForwarder, inspect: GraphInspectState, onGesture: () -> Unit): Modifier =
    pointerInput(forwarder, inspect, onGesture) {
        val velocityTracker = VelocityTracker()
        detectHorizontalDragGestures(
            onDragStart = {
                forwarder.stopFling()
                velocityTracker.resetTracking()
                onGesture()
            },
            onDragEnd = {
                onGesture()
                forwarder.fling(velocityTracker.calculateVelocity().x)
            },
            onDragCancel = { onGesture() },
            onHorizontalDrag = { change, dragAmount ->
                if (!inspect.fingerDown) {
                    change.consume()
                    velocityTracker.addPointerInputChange(change)
                    forwarder.drag(dragAmount)
                }
            }
        )
    }

/**
 * Stops a running fling of [forwarder] at any new touch on the graphs. Observed in the
 * [PointerEventPass.Initial] pass and never consumed, so the graphs still get every event.
 */
fun Modifier.stopsBgFling(forwarder: BgScrollForwarder): Modifier = pointerInput(forwarder) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) forwarder.stopFling()
        }
    }
}

/** The two series a basal layer always needs, for a basal with fewer than two points. */
internal val EMPTY_BASAL = listOf(0.0, 1.0) to listOf(0.0, 0.0)

/**
 * Value in effect at [x] for a sparse change-point-only step series — [points] only stores a new
 * entry when the value changes (see `rebuildBasalGraph`), so a narrow zoom window can contain zero
 * literal points even though the series has a well-defined value throughout it. The value actually
 * in effect at any [x] is whatever the most recent point at-or-before [x] holds (falls back to the
 * first point if [x] precedes all of them).
 */
internal fun stepValueAt(points: List<Pair<Double, Double>>, x: Double): Double? =
    points.lastOrNull { it.first <= x }?.second ?: points.firstOrNull()?.second

/**
 * The points of a step series as (x, value), like `processPoints` in SecondaryGraphCompose.kt, for
 * a step series that has to reach the right edge of the axis. Used for the basal on the BG graph.
 *
 * A step series stores a point only where the value changes (see `rebuildBasalGraph`), plus one
 * closing point at the end of the range it was built for. That closing point is the only thing that
 * carries the line from the last change to the edge, and it is regularly **outside** [maxX]:
 * `OverviewDataCacheImpl.graphEndTime` ends the basal at the newest prediction time, while the axis
 * ends at `TimeRange.toTime` whenever the predictions overlay is off. [filterToRange] then drops it
 * and the line simply stops at the last change - up to an hour short of the edge, because
 * `OverviewData.toTime` is the current time rounded **up** to a whole hour.
 *
 * So the last point is clamped to [maxX] instead of dropped, carrying the value that
 * [stepValueAt] says is in effect there. That is correct however far the producer overshoots, and
 * it cannot fall out of step with the axis again: the producer's end is always at or past [maxX]
 * (equal to it when predictions are on), never before it.
 *
 * Only for step series. On a sampled line (IOB, COB, activity) the same clamp would invent a
 * reading that was never taken.
 */
internal fun processStepPoints(points: List<GraphDataPoint>, minTimestamp: Long, minX: Double, maxX: Double): List<Pair<Double, Double>> {
    val pts = points.map { timestampToX(it.timestamp, minTimestamp) to it.value }.sortedBy { it.first }
    val inRange = filterToRange(pts, minX, maxX)
    if (inRange.isEmpty() || inRange.last().first >= maxX) return inRange
    val edgeValue = stepValueAt(pts, maxX) ?: return inRange
    return inRange + (maxX to edgeValue)
}

/**
 * The highest basal rate in the visible window, in U/h, or 0.0 when there is no basal. The BG graph
 * scales basal to it, so the highest basal in view has the same height whatever was given earlier
 * in the day.
 *
 * [profile] and [actual] are the processed step series (see [processStepPoints]).
 *
 * They are stored sparsely, only where the rate changes (see `rebuildBasalGraph`). A zoom window
 * inside one constant segment, for example a long zero temp, has no point of either series. So the
 * points in the window are not enough: the rate in effect at the window start ([stepValueAt]) counts
 * too, for both series. A high temp basal that started one minute before the window and runs for two
 * hours is drawn across the whole window, but has no point inside it. There is deliberately no
 * fallback to the whole day's values, which flattened the basal when the window held no point.
 * [maxBasal] is used only when the window holds no basal above zero.
 */
internal fun basalWindowMax(
    profile: List<Pair<Double, Double>>,
    actual: List<Pair<Double, Double>>,
    visibleMinX: Double?,
    visibleMaxX: Double?,
    maxBasal: Double
): Double {
    if (maxBasal <= 0.0) return 0.0
    fun inWindow(x: Double) = visibleMinX == null || visibleMaxX == null || x in visibleMinX..visibleMaxX
    val inside = (profile + actual).filter { inWindow(it.first) }.map { it.second }
    val atStart = listOfNotNull(
        visibleMinX?.let { stepValueAt(profile, it) },
        visibleMinX?.let { stepValueAt(actual, it) }
    )
    return (inside + atStart).maxOfOrNull { abs(it) }?.takeIf { it > 0.0 } ?: maxBasal
}

/**
 * Height of the profile icon of a 100% profile on the BG graph, as a fraction of the axis height.
 *
 * The icon is drawn at `percentage / 100 * EPS_HEIGHT_FRACTION` of the height, so a weaker profile
 * sits lower and a stronger one higher. See [epsY].
 */
const val EPS_HEIGHT_FRACTION = 0.75

/**
 * Highest the profile icon may go, as a fraction of the axis height.
 *
 * A profile of more than about 127% would otherwise be drawn above the top edge of the graph and
 * never be seen; it is pinned here instead. The room left above holds the upper half of the icon.
 */
const val EPS_MAX_HEIGHT_FRACTION = 0.95

/**
 * Y of the profile icon of a profile running at [percentage], in the units of the BG axis that runs
 * from [axisMin] to [axisMax].
 *
 * Both bounds must be the ones of the axis that is drawn (the visible window), not of the whole
 * loaded range. With the bounds of the whole range the icon moves away from its height, and out of
 * the graph, as soon as the window is zoomed or scrolled to a different range of values.
 */
fun epsY(percentage: Int, axisMin: Double, axisMax: Double): Double {
    val fraction = (percentage / 100.0 * EPS_HEIGHT_FRACTION).coerceIn(0.0, EPS_MAX_HEIGHT_FRACTION)
    return axisMin + fraction * (axisMax - axisMin)
}

/**
 * Filters data points to only include those within the valid x-axis range.
 *
 * Use this when you have data that might extend beyond the visible time range
 * and you want to exclude out-of-range points from rendering.
 *
 * A point whose y is NaN or infinite is dropped too: Vico cannot draw it and crashes (#5525).
 * [app.aaps.ui.compose.overview.OverviewDataCacheImpl] already removes and reports such values, so
 * this is only the last check.
 *
 * @param dataPoints List of (x, y) coordinate pairs
 * @param minX Minimum X value for the graph range
 * @param maxX Maximum X value for the graph range
 * @return Filtered and sorted list of (x, y) pairs within [minX, maxX]
 */
fun filterToRange(
    dataPoints: List<Pair<Double, Double>>,
    minX: Double,
    maxX: Double
): List<Pair<Double, Double>> {
    return dataPoints
        .filter { (x, y) -> x in minX..maxX && y.isFinite() }
        .sortedBy { (x, _) -> x }  // CRITICAL: Sort by x-value for Vico
}

/**
 * Target point size for layout normalization across all synchronized graphs.
 * Must be >= the largest actual point size used in any graph (currently 30 dp: the largest BG graph
 * marker, 22 dp, in a box grown by the tip gap on both sides, see `MARKER_TIP_GAP`).
 *
 * Every graph includes an invisible normalizer line with this point size (via [createNormalizerLine]).
 * This ensures all charts have the same maxPointSize, which makes Vico compute identical:
 * - `xSpacing` (maxPointSize + pointSpacing) → same content width → pixel scroll sync works
 * - `unscalableStartPadding` (maxPointSize / 2) → same content offset → no start alignment shift
 *
 * Without this, each chart's different point sizes cause different layout, breaking pixel-based sync.
 */
val NORMALIZER_POINT_SIZE: Dp = 30.dp

/**
 * Creates an invisible line with [NORMALIZER_POINT_SIZE] transparent points.
 * Include this in every chart's lines list to normalize layout across synchronized graphs.
 */
fun createNormalizerLine(): LineCartesianLayer.Line =
    LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        areaFill = null,
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                component = ShapeComponent(fill = Fill(Color.Transparent), shape = CircleShape),
                size = NORMALIZER_POINT_SIZE
            )
        )
    )

/**
 * Y data for the normalizer dummy series. Always add this to every chart's lineModel block.
 * Two points at y=0, invisible, just to occupy a series slot for the normalizer line.
 */
val NORMALIZER_Y = listOf(0.0, 0.0)

/**
 * X data for the normalizer dummy series spanning the full chart range.
 * Must reach [maxX] so Vico computes the same scrollable content width across all charts.
 * Without this, charts without prediction data (IOB, COB) have shorter scroll extent
 * than the BG chart, causing them to stop following when scrolling into the forecast area.
 */
fun normalizerX(maxX: Double): List<Double> = listOf(0.0, maxX)

/**
 * Triangle shape pointing upward (apex at top center, flat base at bottom).
 *
 * Used for rendering SMB markers on graphs. The triangle sits on the X axis
 * with the point facing up, making it visually distinct from circle dots.
 */
val TriangleShape: Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f         // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx, 0f)                           // Top center (apex)
    lineTo(cx + baseHalf, size.height / 2f)  // Right base
    lineTo(cx - baseHalf, size.height / 2f)  // Left base
    close()
}

/**
 * Inverted triangle shape pointing downward (flat base at top, apex at bottom), for a manual bolus
 * on the BG graph. The apex sits [tipInset] of the box above the box centre, so the tip stops short
 * of the data point; with no inset it is at the data point's y-coordinate. The base is narrowed by the same share: in a box grown by twice
 * the inset the triangle keeps the proportions of the plain shape and only moves away from the
 * point. The BG graph uses it to keep a marker's tip outside the reading dot.
 */
fun invertedTriangleShape(tipInset: Float = 0f): Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f * (1f - 2f * tipInset)   // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx - baseHalf, 0f)                                 // Top left (base)
    lineTo(cx + baseHalf, 0f)                                 // Top right (base)
    lineTo(cx, size.height * (0.5f - tipInset))               // Bottom center (apex)
    close()
}

/**
 * Triangle pointing upward, drawn in the lower half of its box: apex at the data point's
 * y-coordinate, flat base below it.
 *
 * Vico centers a point component on its data point, and both [TriangleShape] and
 * [invertedTriangleShape] draw in the upper half of the box, so neither can sit below a point.
 * This one does, which is what the carbs half of a treatment marker on the BG graph needs: the
 * bolus points down at the reading from above ([invertedTriangleShape]) and the carbs point up at
 * it from below, so both tips meet at the moment on the curve.
 * Same proportions as the other two.
 */
val TriangleBelowShape: Shape = triangleBelowShape()

/** [TriangleBelowShape] with its apex [tipInset] of the box below the box centre, see [invertedTriangleShape]. */
fun triangleBelowShape(tipInset: Float = 0f): Shape = GenericShape { size, _ ->
    val baseHalf = size.width * 0.3f * (1f - 2f * tipInset)   // Narrow base for sharper triangle
    val cx = size.width / 2f
    moveTo(cx, size.height * (0.5f + tipInset))               // Top center (apex), at the data point
    lineTo(cx + baseHalf, size.height)                        // Right base
    lineTo(cx - baseHalf, size.height)                        // Left base
    close()
}

/**
 * Size of a treatment marker (manual bolus, carbs) per [MarkerTier], the same on every graph.
 * The largest, with the BG graph's tip gap added on both sides, must stay within [NORMALIZER_POINT_SIZE].
 */
internal val MarkerTier.markerSize: Dp
    get() = when (this) {
        MarkerTier.SMALL  -> 12.dp
        MarkerTier.MEDIUM -> 17.dp
        MarkerTier.LARGE  -> 22.dp
    }

/** Size of an SMB marker on the bottom edge of the BG graph, per [MarkerTier]. */
internal val MarkerTier.smbSize: Dp
    get() = when (this) {
        MarkerTier.SMALL  -> 10.dp
        MarkerTier.MEDIUM -> 16.dp
        MarkerTier.LARGE  -> 22.dp
    }

/**
 * The prediction dots at a little more than half the strength of their colour. BG, boluses and carbs
 * are the strongest marks on the graph; a forecast is a weaker layer, like the basal and the SMBs.
 */
private const val PREDICTION_ALPHA = 0.6f

/** The prediction dots a little smaller than the BG dots, so the forecast trails off the curve. */
private val PREDICTION_DOT_SIZE = 3.dp

/**
 * Creates a line for BG prediction series.
 * Transparent connecting line with small filled circle points in the given color, see [PREDICTION_ALPHA].
 * Each prediction type (IOB, COB, UAM, ZT, aCOB) uses a different color.
 */
fun createPredictionLine(color: Color): LineCartesianLayer.Line =
    LineCartesianLayer.Line(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        areaFill = null,
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                component = ShapeComponent(
                    fill = Fill(color.copy(alpha = PREDICTION_ALPHA)),
                    shape = CircleShape
                ),
                size = PREDICTION_DOT_SIZE
            )
        )
    )

/**
 * "Now" vertical dotted line decoration for Vico charts.
 * Draws a dotted vertical line at the current time position across the full chart height.
 * Shared across all graphs (BG, IOB, COB, Treatment Belt) for consistent "now" indication.
 *
 * @param nowX The x-value for "now" (minutes from minTimestamp, via [timestampToX])
 * @param color The line color
 * @param strokeWidthPx Line stroke width in pixels
 * @param dashLengthPx Dash segment length in pixels
 * @param gapLengthPx Gap between dashes in pixels
 */
class NowLine(
    private val nowX: Double,
    private val color: Color,
    private val strokeWidthPx: Float = 2f,
    private val dashLengthPx: Float = 6f,
    private val gapLengthPx: Float = 4f
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            if (xStep == 0.0) return

            // Convert x-value to canvas coordinate (mirrors Vico's internal getDrawX logic)
            val canvasX = layerBounds.left +
                layerDimensions.startPadding +
                layerDimensions.xSpacing * ((nowX - ranges.minX) / xStep).toFloat() -
                scroll

            // Skip if outside visible area
            if (canvasX < layerBounds.left || canvasX > layerBounds.right) return

            with(mutableDrawScope) {
                drawLine(
                    color = this@NowLine.color,
                    start = Offset(canvasX, layerBounds.top),
                    end = Offset(canvasX, layerBounds.bottom),
                    strokeWidth = strokeWidthPx,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(dashLengthPx, gapLengthPx), 0f
                    )
                )
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other ||
            other is NowLine &&
            nowX == other.nowX &&
            color == other.color &&
            strokeWidthPx == other.strokeWidthPx

    override fun hashCode(): Int {
        var result = nowX.hashCode()
        result = 31 * result + color.hashCode()
        result = 31 * result + strokeWidthPx.hashCode()
        return result
    }
}

/**
 * Remember a [NowLine] decoration for the current time.
 * @param nowTimestamp current time in millis — pass a ticker value so the line updates periodically
 */
@Composable
fun rememberNowLine(minTimestamp: Long, nowTimestamp: Long, color: Color): NowLine {
    return remember(minTimestamp, nowTimestamp, color) {
        NowLine(nowX = timestampToX(nowTimestamp, minTimestamp), color = color)
    }
}

/**
 * The second tier of the overview graphs, at a little more than half the strength of its colour: what
 * the loop calculates or guesses. On BG the basal and the profile switch, and every series line
 * on the graphs below BG (IOB, COB and the others). BG, boluses, carbs and meter values are the first
 * tier, at full colour. A line that runs the whole width at full colour has more ink than all the BG dots
 * together, and drew the eye away from BG. The COB failover dots are the exception: small and only where
 * absorption was guessed, they are in full colour so they stand out from the COB line they sit on.
 * The SMBs on BG are between the two tiers, see [SMB_ALPHA].
 */
internal const val SECOND_TIER_ALPHA = 0.6f

/**
 * The strength of the SMB triangles on the bottom edge of the BG graph: weaker than a bolus, a little
 * stronger than the basal line they stand on ([SECOND_TIER_ALPHA]), so the two do not run together.
 * The BG graph mixes this with the background into a solid colour, so triangles that overlap have one
 * tone and the overlap does not look like one more SMB.
 */
internal const val SMB_ALPHA = 0.8f

/** Size of a dot of the grid, see [rememberGridLine]. */
private val GRID_DOT_SIZE = 1.dp

/** Space between two dots of the grid, see [rememberGridLine]. */
private val GRID_DOT_GAP = 6.dp

/**
 * The grid dots are this many times as strong as the theme's grid colour, which is made for solid lines
 * (the baselines and the ticks keep it). A dot covers far less than a line, so it can be crisp, and the
 * gaps keep the grid light.
 */
private const val GRID_DOT_STRENGTH = 1.5f

/**
 * The grid of the overview graphs, the lines at the axis labels and the hour lines: round dots in the
 * grid colour with space between them. Much less ink than a solid line, while each dot stays crisp, so
 * the grid is there when you look for it and does not pull the eye. Round dots and not dashes, so it is
 * not mistaken for the dashed "now" line or the profile basal. The baselines (BG 0, the zero line) stay
 * solid: they are the floor the areas stand on, not grid.
 */
@Composable
internal fun rememberGridLine(): LineComponent {
    val color = AapsTheme.generalColors.graphGrid
    return remember(color) {
        LineComponent(
            fill = Fill(color.copy(alpha = (color.alpha * GRID_DOT_STRENGTH).coerceAtMost(1f))),
            thickness = GRID_DOT_SIZE,
            shape = DashedShape(shape = CircleShape, dashLength = GRID_DOT_SIZE, gapLength = GRID_DOT_GAP)
        )
    }
}

/**
 * Holder for the latest visible x-range, written from [VisibleRangeReporter.drawOverLayers] on
 * every draw pass.
 *
 * Deliberately NOT a Compose `State`: writing Compose state synchronously from the draw phase
 * fights with Vico's own gesture-driven scroll/zoom mutations — the resulting invalidate-during-draw
 * starves pinch-zoom gesture recognition (observed: zoom became unresponsive). A [StateFlow] write
 * invalidates nothing: it only schedules the collector, which runs after the draw pass and writes
 * real Compose state there. Equal values are not emitted, so a redraw without scroll or zoom (or no
 * draw at all, e.g. the app in background) wakes nobody. Do not replace this with a polling loop.
 */
class VisibleRangeHolder {
    private val _value = MutableStateFlow<Pair<Double, Double>?>(null)
    val value: StateFlow<Pair<Double, Double>?> = _value.asStateFlow()

    fun report(range: Pair<Double, Double>) {
        _value.value = range
    }
}

/**
 * Reports the currently visible x-range (same "minutes from minTimestamp" unit as [timestampToX])
 * into [holder] on every draw pass. Purely observational — draws nothing, and never touches
 * Compose state directly (see [VisibleRangeHolder]).
 *
 * Inverse of [NowLine]'s x-value-to-canvas transform: canvasX = layerBounds.left + startPadding +
 * xSpacing * ((x - minX) / xStep) - scroll. Solving for x at the left/right edges of layerBounds
 * gives the visible x-range.
 */
class VisibleRangeReporter(
    private val holder: VisibleRangeHolder
) : Decoration {

    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val xStep = ranges.xStep
            val xSpacing = layerDimensions.xSpacing
            if (xStep == 0.0 || xSpacing <= 0f) return

            val visibleMinX = ranges.minX + xStep * (scroll - layerDimensions.startPadding) / xSpacing
            val visibleWidth = xStep * layerBounds.width / xSpacing
            holder.report(visibleMinX to (visibleMinX + visibleWidth))
        }
    }

    // No equals/hashCode overrides on purpose. Vico compares decorations to decide what to redraw,
    // and this one must compare by identity: two reporters writing to different holders are not
    // interchangeable. A plain (non-data) class already gets exactly that from Any - reference
    // equality and an identity hash - on every platform. The previous explicit pair said the same
    // thing through System.identityHashCode, which does not exist outside the JVM.
}

/**
 * Remember a [VisibleRangeReporter] decoration that writes the visible x-range into [holder]
 * on every draw pass.
 */
@Composable
fun rememberVisibleRangeReporter(holder: VisibleRangeHolder): VisibleRangeReporter {
    return remember(holder) { VisibleRangeReporter(holder) }
}

// =========================================================================
// Axis scaling: tight bounds, round labels
// =========================================================================
//
// Every Y range follows its data in the visible window. The bounds and the labels are two
// separate things:
// - a bound is rounded out only a little (see [boundGrid]), so the curve fills its graph,
// - the labels sit on round values, as many as fit the height of the graph (see
//   [NiceVerticalAxisItemPlacer]). A bound does not need to carry a label.
//
// Before, one "nice numbers" scale (Paul Heckbert) did both. The bounds had to be label values,
// and a short graph has room for only a few labels, so a bound could land almost twice as far out
// as the data: an IOB of 2.9 U got an axis up to 4 or even 5 U.

/** A Y range, rounded out from the data. See [niceScale]. */
data class NiceScale(val min: Double, val max: Double)

/**
 * Rounds [value] to 1, 2, 5 or 10 x 10^n: the nearest one when [round], else the smallest one
 * that is not below [value]. [value] must be > 0.
 */
private fun niceNum(value: Double, round: Boolean): Double {
    val exponent = floor(log10(value))
    val fraction = value / 10.0.pow(exponent)
    val niceFraction = if (round) {
        when {
            fraction < 1.5 -> 1.0
            fraction < 3.0 -> 2.0
            fraction < 7.0 -> 5.0
            else           -> 10.0
        }
    } else {
        when {
            fraction <= 1.0 -> 1.0
            fraction <= 2.0 -> 2.0
            fraction <= 5.0 -> 5.0
            else            -> 10.0
        }
    }
    return niceFraction * 10.0.pow(exponent)
}

/**
 * A bound is rounded out to a multiple of this: about a tenth of [span], as 1, 2 or 5 x 10^n.
 * So it lies at most about a sixth of the span beyond the data, and it still moves in steps, not
 * with every scroll.
 */
private fun boundGrid(span: Double): Double = niceNum(span / 10.0, round = true)

/** A value on the grid that is off by a floating point error must not move one grid step further. */
private const val GRID_EPSILON = 1e-9

private fun ceilToGrid(value: Double, grid: Double): Double = ceil(value / grid - GRID_EPSILON) * grid

private fun floorToGrid(value: Double, grid: Double): Double = floor(value / grid + GRID_EPSILON) * grid

/**
 * [min] and [max] rounded out to [boundGrid] of the span. Free range, no zero or pivot anchor:
 * used for BG and for series like VAR_SENSITIVITY and HEART_RATE. A zero-width range is widened
 * by 1, so the axis never collapses.
 */
fun niceScale(min: Double, max: Double): NiceScale {
    val safeMax = if (max > min) max else min + 1.0
    val grid = boundGrid(safeMax - min)
    return NiceScale(floorToGrid(min, grid), ceilToGrid(safeMax, grid))
}

/**
 * How far above the real data a predicted curve may pull the top of the BG axis, in mg/dl.
 * Converted to the user's units where it is used.
 */
const val PREDICTION_AXIS_HEADROOM_MGDL = 54.0

/**
 * The value the top of the BG axis is fitted to. A real value ([realMax]: readings, calibrations,
 * BG checks) widens the axis freely, and so does [highMark]. A predicted value ([predictionMax])
 * counts only up to [headroom] above the higher of those two: a COB curve that runs off towards
 * 20 mmol/L used to pull the axis up to 20 and press the real readings together at the bottom of
 * the graph. Above the cap the curve is clipped at the top edge, which still shows that it is
 * heading there. Downwards there is no cap, a predicted low must stay in view.
 */
fun bgAxisTop(realMax: Double?, predictionMax: Double?, highMark: Double, headroom: Double): Double {
    val realTop = maxOf(realMax ?: highMark, highMark)
    val predictionTop = predictionMax?.coerceAtMost(realTop + headroom) ?: realTop
    return maxOf(realTop, predictionTop)
}

/**
 * The top of the BG axis, raised a little so the amount above a bolus marker fits. Without this a
 * bolus near the top of the graph has no room for its amount, and the amount is not drawn.
 *
 * [bolusReadings] are the glucose values the bolus markers in view stand on. [roomFraction] is the
 * part of the axis height that a marker and its amount need above that value. The axis starts at 0,
 * so a top of `reading / (1 - roomFraction)` leaves that part free.
 *
 * The raise is at most [BOLUS_ROOM_MAX_GRID_STEPS] grid steps of [dataTop] (10 -> 12 mmol/L). One
 * step was not enough for a bolus on a reading at the high mark. Where two are not enough either,
 * the amount stays hidden as before.
 */
fun bgAxisTopWithBolusRoom(dataTop: Double, bolusReadings: List<Double>, roomFraction: Double): Double {
    val highest = bolusReadings.maxOrNull() ?: return dataTop
    if (roomFraction <= 0.0 || roomFraction >= 1.0 || dataTop <= 0.0) return dataTop
    val needed = highest / (1.0 - roomFraction)
    return needed.coerceIn(dataTop, dataTop + BOLUS_ROOM_MAX_GRID_STEPS * boundGrid(dataTop))
}

/** How many grid steps [bgAxisTopWithBolusRoom] may raise the top of the BG axis. */
private const val BOLUS_ROOM_MAX_GRID_STEPS = 2

/** Rounds [value] up to [boundGrid] of itself, for a lone bound. 0 for a value that is not positive. */
fun niceUp(value: Double): Double {
    if (value <= 0.0) return 0.0
    return ceilToGrid(value, boundGrid(value))
}

/**
 * Minimum half-width for SENSITIVITY's pivot scale (see [niceScaleAroundPivot]'s `minDeviation`
 * param) — below this, snap to a fixed 95%/100%/105% scale instead of nice-ifying a near-zero
 * deviation (e.g. a SENS ratio sitting flat around 100%).
 */
const val SENS_MIN_DEVIATION = 5.0

/**
 * A range symmetric around [pivot] (e.g. SENSITIVITY around 100%, DEV_SLOPE around 0), so
 * [pivot] always lands exactly in the middle of the axis. Rounding [min] and [max] on their own
 * (via [niceScale]) would not keep it there.
 */
fun niceScaleAroundPivot(min: Double, max: Double, pivot: Double, minDeviation: Double = 0.0): NiceScale {
    val rawDeviation = maxOf(abs(pivot - min), abs(max - pivot))
    // Below the floor (e.g. SENS sitting flat around 100%): a fixed pivot ± minDeviation
    // (95..105%) instead of a range tight around a near-zero deviation (e.g. 99.5..100.5).
    if (minDeviation > 0.0 && rawDeviation <= minDeviation) return NiceScale(pivot - minDeviation, pivot + minDeviation)
    val deviation = niceUp(if (rawDeviation > 0.0) rawDeviation else 1.0)
    return NiceScale(pivot - deviation, pivot + deviation)
}

/**
 * Zero-floor axis range, disparity-aware. When the negative excursion is tiny next to the
 * positive side (ratio >= [disparityRatio]), the two sides are rounded each on its own, so the
 * negative part stays a thin sliver instead of being rounded out to the grid of the whole range.
 * When the two sides are comparable, both are rounded on one grid.
 * Used by [AxisRule.ZeroFloor].
 */
fun zeroFloorNiceRange(dataMin: Double, dataMax: Double, disparityRatio: Double = 10.0): NiceScale {
    if (dataMin >= 0.0) return niceScale(0.0, dataMax)
    val absMin = -dataMin
    val ratio = if (absMin > 0.0) dataMax / absMin else Double.MAX_VALUE
    return if (ratio >= disparityRatio) NiceScale(-niceUp(absMin), niceUp(dataMax))
    else niceScale(dataMin, dataMax)
}

/**
 * Labels are at least this many label heights apart, which leaves half a label of free space
 * between two of them. Vico packs labels with no space at all, and on a short graph that reads as
 * one block of numbers.
 */
internal const val AXIS_LABEL_SPACING = 1.5

/**
 * The values to label on an axis from [min] to [max] that is [axisHeight] px high, with labels
 * [labelHeight] px high: the multiples of the smallest 1, 2 or 5 x 10^n step that keeps the labels
 * [AXIS_LABEL_SPACING] label heights apart. A taller graph gets a finer step: 0, 0.5, 1, 1.5 U
 * instead of 0, 1 U.
 *
 * Multiples of the step, not steps counted from [min], so the labels are round numbers whatever the
 * bounds are, and 0 is a label whenever it is on the axis (SENS' 100% too, for any step up to 100).
 * Only the values in [labelMin]..[labelMax] are returned.
 *
 * When that spacing leaves fewer than two labels, they may come closer, down to just touching. One
 * label alone says nothing about the scale. On the 100 dp IOB graph an IOB of 4.4 U would otherwise
 * get only "0": the step is 5, and the labels stop at the IOB top of 4.5.
 */
internal fun niceAxisLabelValues(
    min: Double,
    max: Double,
    axisHeight: Float,
    labelHeight: Float,
    labelMin: Double = Double.NEGATIVE_INFINITY,
    labelMax: Double = Double.POSITIVE_INFINITY
): List<Double> {
    val span = max - min
    if (!(span > 0.0)) return emptyList()
    val low = maxOf(min, labelMin)
    val high = minOf(max, labelMax)
    if (low > high) return emptyList()

    fun labels(spacing: Double): List<Double> {
        // While the axis is measured for its width there may be no height yet. Any round step does
        // there: the widest label is at one end of the axis either way.
        val minStep = if (axisHeight > 0f && labelHeight > 0f) span * labelHeight * spacing / axisHeight else span / 4.0
        val step = niceNum(minStep, round = false)
        val first = ceil(low / step - GRID_EPSILON).toLong()
        val last = floor(high / step + GRID_EPSILON).toLong()
        return (first..last).map { it * step }
    }

    return labels(AXIS_LABEL_SPACING).takeIf { it.size >= 2 } ?: labels(spacing = 1.0)
}

/**
 * Places the labels and grid lines of a vertical axis on [niceAxisLabelValues]. The margins come
 * from Vico's own step placer.
 *
 * [labelMin] and [labelMax] keep labels off a part of the axis the series does not reach: the IOB
 * axis goes on above IOB to leave room for basal (see [graphAxes]), and a zero-aligned axis can
 * reach below the series' own floor, where a label would suggest a value it never has.
 *
 * A data class, so two placers with the same limits are equal and the graph does not redraw
 * when nothing changed.
 */
internal data class NiceVerticalAxisItemPlacer(
    private val labelMin: Double = Double.NEGATIVE_INFINITY,
    private val labelMax: Double = Double.POSITIVE_INFINITY
) : VerticalAxis.ItemPlacer by VerticalAxis.ItemPlacer.step() {

    override fun getLabelValues(context: CartesianDrawingContext, axisHeight: Float, maxLabelHeight: Float, position: Axis.Position.Vertical): List<Double> =
        labelValues(context, axisHeight, maxLabelHeight, position)

    override fun getWidthMeasurementLabelValues(context: CartesianMeasuringContext, axisHeight: Float, maxLabelHeight: Float, position: Axis.Position.Vertical): List<Double> =
        labelValues(context, axisHeight, maxLabelHeight, position)

    private fun labelValues(context: CartesianMeasuringContext, axisHeight: Float, maxLabelHeight: Float, position: Axis.Position.Vertical): List<Double> {
        val range = context.ranges.getYRange(position)
        return niceAxisLabelValues(range.minY, range.maxY, axisHeight, maxLabelHeight, labelMin, labelMax)
    }
}

/**
 * The labels of an axis whose series has no values: none, so an empty frame does not show a scale
 * it does not have (next to a series on the other axis it was read as that one's scale). The axis
 * is still measured with one label, so it keeps its width and the hour lines stay under those of
 * the other graphs.
 */
internal object NoLabelsAxisItemPlacer : VerticalAxis.ItemPlacer by VerticalAxis.ItemPlacer.step() {

    override fun getLabelValues(context: CartesianDrawingContext, axisHeight: Float, maxLabelHeight: Float, position: Axis.Position.Vertical): List<Double> =
        emptyList()

    override fun getWidthMeasurementLabelValues(context: CartesianMeasuringContext, axisHeight: Float, maxLabelHeight: Float, position: Axis.Position.Vertical): List<Double> =
        listOf(0.0)
}

// =========================================================================
// Activity overlay scaling
// =========================================================================

/**
 * Fraction of the space above the zero line that the activity overlay's positive peak may use.
 *
 * The activity curve is never the primary series of a graph — it is always drawn on top of another
 * series (BG or IOB), inside that host's own axis, and its own axis is never shown. So it only
 * needs to stay inside the frame and keep a readable height; it deliberately does not fill the
 * host's full range.
 */
const val ACTIVITY_HEIGHT_FRACTION = 0.8

/**
 * Linear map of an activity curve into a host graph's Y coordinates: activity 0 is drawn at
 * [zeroLevel], and one unit of activity is [scale] host units. See [activityOverlayScale].
 */
data class ActivityOverlayScale(val zeroLevel: Double, val scale: Double) {

    /** Host-axis Y coordinate for an activity [value]. */
    fun map(value: Double) = zeroLevel + value * scale
}

/**
 * Scale factor for drawing the insulin activity curve inside a host graph's axis.
 *
 * The activity overlay has no axis of its own — Vico only has a start and an end vertical axis and
 * both are already taken on every graph that shows activity, so the points must be converted into
 * the host axis' own units before they reach the model. This computes that conversion.
 *
 * The host scale is never modified to fit the activity. The caller passes the room that already
 * exists on each side of [zeroLevel] and the result is sized to fit inside it:
 * - positive side: the nice-ified activity max plots at [heightFraction] of [roomAbove], leaving a
 *   margin below the top of the host graph.
 * - negative side: the nice-ified activity min plots at most at [roomBelow] below [zeroLevel]. No
 *   margin here — [roomBelow] is already small, and a negative excursion is the rare case.
 *
 * One single factor is used for both sides, so the curve stays linear. The smaller of the two
 * limits wins — meaning a deep negative excursion shrinks the whole curve rather than clipping it.
 * A window holding only negative activity is scaled by its negative side alone.
 *
 * When [roomBelow] is 0 the negative side is ignored and the positive side keeps its full scale;
 * the negative tail is then clipped at the host's floor. On the BG graph [roomBelow] is the space
 * between the low mark and the top of the basal, which takes the bottom of the graph: the tail
 * stops above the basal instead of being drawn over it.
 *
 * [activityMin] and [activityMax] are taken from the visible window only, like every other scale in
 * these graphs. They are nice-ified ([zeroFloorNiceRange]) even though no label is ever drawn from
 * them, so the curve's height steps in discrete jumps instead of wobbling on every scroll tick.
 *
 * A window whose activity is zero everywhere returns a zero scale, so the caller draws nothing.
 */
fun activityOverlayScale(
    activityMin: Double,
    activityMax: Double,
    zeroLevel: Double,
    roomAbove: Double,
    roomBelow: Double,
    heightFraction: Double = ACTIVITY_HEIGHT_FRACTION
): ActivityOverlayScale {
    // Activity is zero across the whole window (no insulin on board) — there is no curve to draw.
    // This has to be caught before the nice-ification: zeroFloorNiceRange(0.0, 0.0) comes back as
    // 0..1, because niceScale widens a zero-width range by 1 so that the axis never collapses.
    // That would give a positive scale and draw a flat line on [zeroLevel] — on the BG graph
    // that is the low mark, the LOW band, where it reads as a second
    // target line.
    if (activityMin == 0.0 && activityMax == 0.0) return ActivityOverlayScale(zeroLevel, 0.0)
    val nice = zeroFloorNiceRange(activityMin, activityMax)
    val positiveLimit = if (nice.max > 0.0) roomAbove * heightFraction / nice.max else Double.MAX_VALUE
    val negativeLimit = if (nice.min < 0.0 && roomBelow > 0.0) roomBelow / -nice.min else Double.MAX_VALUE
    val scale = minOf(positiveLimit, negativeLimit)
    // Both sides unconstrained means there is nothing to draw (no data, or no room at all on the
    // only side that has data) — a zero scale makes the caller skip the series.
    return ActivityOverlayScale(zeroLevel, if (scale == Double.MAX_VALUE) 0.0 else maxOf(scale, 0.0))
}
