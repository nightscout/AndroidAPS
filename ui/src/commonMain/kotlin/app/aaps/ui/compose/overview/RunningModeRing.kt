package app.aaps.ui.compose.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LABEL_MAX_FONT_SCALE
import app.aaps.core.ui.compose.LimitFontScale
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.chips.SceneBadge
import app.aaps.ui.compose.overview.chips.isStopped
import app.aaps.ui.compose.overview.chips.toColor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * BG with the running mode around it, as one tap target that opens the running mode.
 *
 * - The mode is an arrow on an outer ring, on the left side of the circle: the trend arrow is drawn at
 *   the top, on the right or at the bottom, never there. The arrow is made of dashes that grow toward
 *   its head and runs up, in the mode's colour. When the loop does not run (suspended, disconnected,
 *   disabled) a pause mark takes the place of the head. An unknown mode has no arrow.
 * - SMB is the small insulin triangle of the old running-mode icon, in the bottom right corner: filled
 *   when SMB runs, only its outline when it is on but not allowed now, none when it is off.
 * - The time left of a temporary mode, and the scene badge when a scene set the mode, sit at the top
 *   left, above the arrow.
 *
 * A screen reader reads BG first, as its own stop, then the mode, SMB, the time left and the scene as one
 * button. BG lies over the button, so a tap on BG reaches the button too.
 *
 * @param modeName the name of the mode, read by a screen reader
 * @param remaining the time left of a temporary mode, e.g. "25 min", or empty
 * @param enabled false where the mode may not be changed from here: then a tap does nothing
 * @param bg the BG circle, drawn in the middle
 */
@Composable
internal fun RunningModeRing(
    mode: RM.Mode?,
    modeName: String,
    remaining: String,
    sceneManaged: Boolean,
    smbState: SmbState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circleSize: Dp = AapsSpacing.bgCircleSize * LocalAapsScale.current,
    bg: @Composable () -> Unit
) {
    val color = mode?.toColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    val smbColor = ElementType.INSULIN.color()
    val size = runningModeRingSize(circleSize)
    val unit = circleSize / CIRCLE_UNITS
    val haptic = LocalHapticFeedback.current
    // One group for a screen reader, in which BG comes first
    Box(modifier = modifier.size(size).semantics { isTraversalGroup = true }) {
        // The button: the arrow, SMB, the time left and the scene, read as one after BG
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
                if (mode != null) drawModeArrow(color, stopped = mode.isStopped())
                drawSmbMark(smbState, smbColor)
            }
            // Says SMB in words, read in the button after the mode. On the triangle and as large as it: a node with
            // no size is left out of what a screen reader gets.
            val smbDescription = when (smbState) {
                SmbState.OFF     -> null
                SmbState.ON      -> stringResource(CoreUiStrings.smb_shortname)
                SmbState.BLOCKED -> stringResource(CoreUiStrings.smb_not_allowed_now)
            }
            if (smbDescription != null) {
                Box(
                    modifier = Modifier
                        .offset(x = unit * (LEFT_UNITS + CIRCLE_UNITS - SMB_SIZE), y = unit * (TOP_UNITS + CIRCLE_UNITS - SMB_SIZE))
                        .size(unit * SMB_SIZE)
                        .semantics { contentDescription = smbDescription }
                )
            }
            if (remaining.isNotEmpty() || sceneManaged) {
                // In the free corner above the arrow. Not larger than a label: a larger one would reach the ring.
                LimitFontScale(LABEL_MAX_FONT_SCALE) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        if (remaining.isNotEmpty()) Text(text = remaining, style = MaterialTheme.typography.labelMedium, color = color)
                        if (sceneManaged) SceneBadge()
                    }
                }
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
        dashes += ArrowDash(startAngle = angle, sweepAngle = end - angle, width = 1f + 4f * t, alpha = 0.35f + 0.65f * t)
        angle = end + 4f - 2.5f * t
    }
    return dashes
}

/** A unit of the drawing in pixels: the circle is CIRCLE_UNITS across. */
private val DrawScope.unit: Float get() = size.width / RING_WIDTH_UNITS

/** The centre of the BG circle: not the middle of the drawing, which is wider on the left for the arrow. */
private val DrawScope.circleCenter: Offset
    get() = Offset((LEFT_UNITS + CIRCLE_UNITS / 2) * unit, (TOP_UNITS + CIRCLE_UNITS / 2) * unit)

private fun DrawScope.drawModeArrow(color: Color, stopped: Boolean) {
    val radius = ARROW_RADIUS * unit
    val topLeft = Offset(circleCenter.x - radius, circleCenter.y - radius)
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

/** The SMB triangle, pointing up, in the bottom right corner of the circle's square, its bottom level with the circle's bottom. */
private fun DrawScope.drawSmbMark(state: SmbState, color: Color) {
    if (state == SmbState.OFF) return
    val half = SMB_SIZE / 2 * unit
    val edge = CIRCLE_UNITS / 2 * unit
    val cx = circleCenter.x + edge - half
    val cy = circleCenter.y + edge - half
    val path = Path().apply {
        moveTo(cx, cy - half)
        lineTo(cx + half, cy + half)
        lineTo(cx - half, cy + half)
        close()
    }
    if (state == SmbState.ON) drawPath(path, color)
    else drawPath(path, color, style = Stroke(width = SMB_OUTLINE * unit, join = StrokeJoin.Round))
}

private fun DrawScope.pointAt(angle: Float, radius: Float): Offset {
    val rad = angle / 180.0 * PI
    return Offset(circleCenter.x + radius * cos(rad).toFloat(), circleCenter.y + radius * sin(rad).toFloat())
}

// All sizes in units of the BG circle, which is CIRCLE_UNITS across: with the normal circle of 126 dp a unit is 1 dp.

/** The BG circle across. */
private const val CIRCLE_UNITS = 126f

/** Room left of the circle: the arrow, its head and the pause mark reach about 15 out. */
private const val LEFT_UNITS = 19f

/** Room on the other sides: the trend arrow reaches about 7 out of the circle at the top, the right and the bottom. */
private const val EDGE_UNITS = 8f
private const val TOP_UNITS = EDGE_UNITS

/** The whole drawing: the circle, the room for the arrow on the left and for the trend arrow elsewhere. */
private const val RING_WIDTH_UNITS = LEFT_UNITS + CIRCLE_UNITS + EDGE_UNITS
private const val RING_HEIGHT_UNITS = TOP_UNITS + CIRCLE_UNITS + EDGE_UNITS

/** The arrow's ring, about 8 dp outside the BG ring. */
private const val ARROW_RADIUS = 74f

/** How far left of the circle's centre the arrow reaches: the outer corner of its head. */
private const val ARROW_REACH = 78f

/** From a little below 8 o'clock up to a little above 9 o'clock. */
private const val ARROW_START = 125f
private const val ARROW_END = 195f

/** A last piece shorter than this is left out. */
private const val MIN_DASH = 2f

private const val HEAD_LENGTH = 10f
private const val HEAD_HALF_WIDTH = 6.5f

private val PAUSE_ANGLES = listOf(ARROW_END + 6f, ARROW_END + 13f)
private const val PAUSE_HALF_LENGTH = 6f
private const val PAUSE_WIDTH = 3.5f

/** As the triangle on the old running-mode chip, 13 dp. */
private const val SMB_SIZE = 13f
private const val SMB_OUTLINE = 1.5f
