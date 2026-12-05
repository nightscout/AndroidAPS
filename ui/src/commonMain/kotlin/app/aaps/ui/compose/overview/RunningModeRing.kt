package app.aaps.ui.compose.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import app.aaps.core.data.model.RM
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.ui.compose.overview.chips.isStopped
import app.aaps.ui.compose.overview.chips.toColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * BG with the running mode around it, as one tap target that opens the running mode.
 *
 * The mode is an arrow on an outer ring, on the left side of the circle: the trend is drawn at the top, on
 * the right or at the bottom, never there. The arrow is made of dashes that grow toward its head and runs
 * up from below 8 o'clock to about half past 10, in the mode's colour. So long, it bends around BG and its
 * head points to the top of the circle, not straight up: it reads as going around, not as "BG up". When
 * the loop does not run (suspended, disconnected, disabled) a pause mark takes the place of the head. An
 * unknown mode has no arrow. The mode's name, its time left and SMB are in the pill, see [OverviewPill].
 *
 * While the calculation after a new reading runs ([updateProgress]), a light runs along the arrow toward its
 * head, as far as the calculation has got, in step with the progress ring in BG: the loop is at work. A
 * stopped loop stays still. Moving means running, and the trend never moves, so the arrow is not taken for it.
 *
 * A screen reader reads BG first, as its own stop, then the mode as a button. BG lies over the button, so a
 * tap on BG reaches the button too.
 *
 * @param modeName the name of the mode, read by a screen reader
 * @param enabled false where the mode may not be changed from here: then a tap does nothing
 * @param updateProgress how far the calculation after this reading has got, 0 to 1, or 0 when none runs
 * @param bg the BG circle, drawn in the middle
 */
@Composable
internal fun RunningModeRing(
    mode: RM.Mode?,
    modeName: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    updateProgress: Float = 0f,
    circleSize: Dp = AapsSpacing.bgCircleSize * LocalAapsScale.current,
    bg: @Composable () -> Unit
) {
    val color = mode?.toColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    val size = runningModeRingSize(circleSize)
    val unit = circleSize / CIRCLE_UNITS
    val haptic = LocalHapticFeedback.current
    // One group for a screen reader, in which BG comes first
    Box(modifier = modifier.size(size).semantics { isTraversalGroup = true }) {
        // The button: the arrow, read as the mode after BG
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = null,
                    // Round, as the thing tapped
                    indication = ripple(bounded = false, radius = size.width / 2),
                    onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }
                )
                .semantics { contentDescription = modeName }
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                if (mode != null) drawModeArrow(color, stopped = mode.isStopped(), progress = updateProgress)
            }
        }
        // The circle where the ring is drawn around it. BG brings its own padding, so it is centred on that
        // place and may reach out of it. Over the button, which a tap on it reaches, as BG handles no taps.
        Box(
            modifier = Modifier
                .offset(x = unit * LEFT_UNITS, y = unit * TOP_UNITS)
                .size(circleSize)
                .wrapContentSize(unbounded = true)
                // BG before the mode: it is what the overview is looked at for
                .semantics { isTraversalGroup = true; traversalIndex = BG_TRAVERSAL_INDEX }
        ) {
            bg()
        }
    }
}

/** Before the running-mode button, which has the default 0. */
private const val BG_TRAVERSAL_INDEX = -1f

/**
 * The whole size of [RunningModeRing]: the BG circle of [circleSize] and the room around it, wide on the
 * left for the arrow, narrow on the other sides, where only the trend arrow reaches out of the circle.
 */
internal fun runningModeRingSize(circleSize: Dp): DpSize =
    DpSize(circleSize * (RING_WIDTH_UNITS / CIRCLE_UNITS), circleSize * (RING_HEIGHT_UNITS / CIRCLE_UNITS))

/** How far in from the left of [RunningModeRing] the arrow begins: what is seen starts there, not at the edge. */
internal fun runningModeRingVisibleStart(circleSize: Dp): Dp = circleSize * ((LEFT_UNITS + CIRCLE_UNITS / 2 - ARROW_REACH) / CIRCLE_UNITS)

/** How far in from the right of [RunningModeRing] the circle ends: the room there is only for a trend arrow pointing right. */
internal fun runningModeRingVisibleEnd(circleSize: Dp): Dp = circleSize * (EDGE_UNITS / CIRCLE_UNITS)

/** One dash of the running-mode arrow: where it starts and how long it is in degrees, its width in units, its strength. */
internal data class ArrowDash(val startAngle: Float, val sweepAngle: Float, val width: Float, val alpha: Float)

/**
 * The dashes of the arrow, from its tail to the head: each a little longer, thicker and stronger than the
 * one before, with smaller gaps. Angles as in `drawArc`: 0° on the right, growing clockwise.
 */
internal fun arrowDashes(): List<ArrowDash> {
    val span = ARROW_END - ARROW_START
    val dashes = mutableListOf<ArrowDash>()
    var angle = ARROW_START
    while (ARROW_END - angle > MIN_DASH) {
        val t = (angle - ARROW_START) / span
        val end = min(angle + 3f + 5f * t, ARROW_END)
        dashes += ArrowDash(startAngle = angle, sweepAngle = end - angle, width = 1f + DASH_GROWTH * t, alpha = 0.35f + 0.65f * t)
        angle = end + 4f - 2.5f * t
    }
    return dashes
}

/** A unit of the drawing in pixels: the circle is CIRCLE_UNITS across. */
private val DrawScope.unit: Float get() = size.width / RING_WIDTH_UNITS

/** The centre of the BG circle: not the middle of the drawing, which is wider on the left for the arrow. */
private val DrawScope.circleCenter: Offset
    get() = Offset((LEFT_UNITS + CIRCLE_UNITS / 2) * unit, (TOP_UNITS + CIRCLE_UNITS / 2) * unit)

/**
 * How strong the light is on a dash whose middle is [at] along the arrow (0 at the tail, 1 at the head)
 * while the calculation has got to [progress]: full where it is, fading out over [LIGHT_REACH] each way.
 */
internal fun lightOn(at: Float, progress: Float): Float =
    if (progress <= 0f || progress >= 1f) 0f else (1f - abs(at - progress) / LIGHT_REACH).coerceAtLeast(0f)

private fun DrawScope.drawModeArrow(color: Color, stopped: Boolean, progress: Float) {
    val radius = ARROW_RADIUS * unit
    val topLeft = Offset(circleCenter.x - radius, circleCenter.y - radius)
    val span = ARROW_END - ARROW_START
    for (dash in arrowDashes()) {
        drawArc(
            color = color.copy(alpha = color.alpha * dash.alpha),
            startAngle = dash.startAngle,
            sweepAngle = dash.sweepAngle,
            useCenter = false,
            topLeft = topLeft,
            size = Size(2 * radius, 2 * radius),
            style = Stroke(width = dash.width * unit)
        )
        // The light: the dash at full strength and a little thicker, a stopped loop has none
        val light = if (stopped) 0f else lightOn((dash.startAngle + dash.sweepAngle / 2 - ARROW_START) / span, progress)
        if (light > 0f) {
            drawArc(
                color = color.copy(alpha = color.alpha * light),
                startAngle = dash.startAngle,
                sweepAngle = dash.sweepAngle,
                useCenter = false,
                topLeft = topLeft,
                size = Size(2 * radius, 2 * radius),
                style = Stroke(width = (dash.width + LIGHT_EXTRA_WIDTH) * unit, cap = StrokeCap.Round)
            )
        }
    }
    if (stopped) {
        // Two short bars across the ring just after the end, like a pause sign
        for (angle in PAUSE_ANGLES) {
            drawLine(
                color = color,
                start = pointAt(angle, radius - PAUSE_HALF_LENGTH * unit),
                end = pointAt(angle, radius + PAUSE_HALF_LENGTH * unit),
                strokeWidth = PAUSE_WIDTH * unit,
                cap = StrokeCap.Round
            )
        }
    } else {
        // The head points the way the ring runs at the end: clockwise, so up on the left side
        val end = pointAt(ARROW_END, radius)
        val rad = ARROW_END / 180.0 * PI
        val along = Offset(-sin(rad).toFloat(), cos(rad).toFloat())
        val across = Offset(cos(rad).toFloat(), sin(rad).toFloat())
        drawPath(
            path = Path().apply {
                val tip = end + along * (HEAD_LENGTH * unit)
                val left = end + across * (HEAD_HALF_WIDTH * unit)
                val right = end - across * (HEAD_HALF_WIDTH * unit)
                moveTo(tip.x, tip.y)
                lineTo(left.x, left.y)
                lineTo(right.x, right.y)
                close()
            },
            color = color
        )
    }
}

private fun DrawScope.pointAt(angle: Float, radius: Float): Offset {
    val rad = angle / 180.0 * PI
    return Offset(circleCenter.x + radius * cos(rad).toFloat(), circleCenter.y + radius * sin(rad).toFloat())
}

// All sizes in units of the BG circle, which is CIRCLE_UNITS across: with the normal circle of 126 dp a unit is 1 dp.

/** The BG circle across. */
private const val CIRCLE_UNITS = 126f

/** Room left of the circle: the arrow reaches about 15 out of it at 9 o'clock. */
private const val LEFT_UNITS = 19f

/**
 * Room on the other sides: the trend's point reaches 8 out of the circle at the top, the right and the bottom.
 * At the top left the arrow's head and the pause mark stay inside it too.
 */
private const val EDGE_UNITS = 8f
private const val TOP_UNITS = EDGE_UNITS

/** The whole drawing: the circle, the room for the arrow on the left and for the trend arrow elsewhere. */
private const val RING_WIDTH_UNITS = LEFT_UNITS + CIRCLE_UNITS + EDGE_UNITS
private const val RING_HEIGHT_UNITS = TOP_UNITS + CIRCLE_UNITS + EDGE_UNITS

/** The arrow's ring, about 14 dp outside the BG ring: away from the trend's point, which reaches 8 out. */
private const val ARROW_RADIUS = 77f

/** How far left of the circle's centre the arrow reaches: its dashes at 9 o'clock, about half their width out. */
private const val ARROW_REACH = 78f

/** From a little below 8 o'clock up to about half past 10. */
private const val ARROW_START = 125f
private const val ARROW_END = 228f

/** A last piece shorter than this is left out. */
private const val MIN_DASH = 2f

/** How much thicker than 1 the dashes get toward the head: thin, so the arrow stays lighter than BG and the trend. */
private const val DASH_GROWTH = 2.5f

private const val HEAD_LENGTH = 9f
private const val HEAD_HALF_WIDTH = 5.5f

/** The pause mark: two short bars across the ring after the end, inside the room at the top left. */
private val PAUSE_ANGLES = listOf(ARROW_END + 5f, ARROW_END + 10f)
private const val PAUSE_HALF_LENGTH = 5f
private const val PAUSE_WIDTH = 3f

/** The light while the calculation runs: how far along the arrow it fades out, and how much thicker the lit dashes get. */
private const val LIGHT_REACH = 0.15f
private const val LIGHT_EXTRA_WIDTH = 1.5f
