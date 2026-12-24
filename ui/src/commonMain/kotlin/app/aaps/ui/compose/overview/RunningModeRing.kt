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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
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
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.chips.isNormal
import app.aaps.ui.compose.overview.chips.isStopped
import app.aaps.ui.compose.overview.chips.toColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * BG with the running mode in its ring, as one tap target that opens the running mode.
 *
 * The mode takes the left part of the BG ring, the part the trend never uses (it is drawn at the top, on the
 * right or at the bottom): an arrow of dashes that grow toward its head, from a little below 8 o'clock up to
 * 10 o'clock, in the mode's colour. The BG ring keeps the rest, with a gap at the arrow's head and tail, see
 * [bgRingArc]. So the whole circle has the shape of the loop icon. When the loop does not run (suspended,
 * disconnected, disabled) the dashes end a little earlier and a pause sign takes the place of the head. An
 * unknown mode has no arrow, and the BG ring is whole. The mode's name and time left are in the pill when it is
 * not the normal closed loop, see [OverviewPill].
 *
 * In the normal closed loop SMB is the graph's own SMB sign at the arrow's tail: a triangle in the insulin
 * colour, pointing up, filled when SMB can run, only its outline when it is on but not allowed now, none when
 * it is off (see [SmbState]). SMB runs only in closed loop, so it shows only there.
 *
 * While the calculation after a new reading runs ([updateProgress]), a light runs along the arrow toward its
 * head, as far as the calculation has got, in step with the progress ring in BG: the loop is at work. A
 * stopped loop stays still. Moving means running, and the trend never moves, so the arrow is not taken for it.
 *
 * A screen reader reads BG first, as its own stop, then the mode and SMB as a button, e.g. "Closed Loop, SMB".
 * BG lies over the button, so a tap on BG reaches the button too.
 *
 * @param modeName the name of the mode, read by a screen reader
 * @param smbState SMB, shown and read only in the normal closed loop
 * @param enabled false where the mode may not be changed from here: then a tap does nothing
 * @param updateProgress how far the calculation after this reading has got, 0 to 1, or 0 when none runs
 * @param bg the BG circle, drawn in the middle; its ring should leave the arrow's place free, see [bgRingArc]
 */
@Composable
internal fun RunningModeRing(
    mode: RM.Mode?,
    modeName: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    smbState: SmbState = SmbState.OFF,
    updateProgress: Float = 0f,
    circleSize: Dp = AapsSpacing.bgCircleSize * LocalAapsScale.current,
    bg: @Composable () -> Unit
) {
    val color = mode?.toColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    val smb = shownSmb(mode, smbState)
    val smbColor = ElementType.INSULIN.color()
    val description = smb.spokenRef()?.let { stringResource(InterfacesStrings.values_with_comma, modeName, stringResource(it)) } ?: modeName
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
                .semantics { contentDescription = description }
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawRunningMode(mode = mode, color = color, smbState = smb, smbColor = smbColor, progress = updateProgress)
            }
        }
        // The circle where the ring is drawn in it. BG brings its own padding, so it is centred on that place
        // and may reach out of it. Over the button, which a tap on it reaches, as BG handles no taps.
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

/** SMB as it is shown with this [mode]: only in the normal closed loop, because SMB runs only there. */
internal fun shownSmb(mode: RM.Mode?, smbState: SmbState): SmbState = if (mode?.isNormal() == true) smbState else SmbState.OFF

/**
 * What a screen reader reads for SMB after the mode's name, for example the "SMB" of "Closed Loop, SMB", or
 * null when SMB is not shown.
 */
internal fun SmbState.spokenRef(): TextRef? = when (this) {
    SmbState.OFF     -> null
    SmbState.ON      -> CoreUiStrings.smb_shortname
    SmbState.BLOCKED -> CoreUiStrings.smb_not_allowed_now
}

/**
 * The running-mode arrow and SMB, in a drawing of the size of [RunningModeRing] (see [runningModeRingSize]).
 * Also drawn by the glucose circle widget, on a bitmap.
 *
 * @param mode the running mode, or null when not known: then there is no arrow
 * @param color the mode's colour
 * @param smbState SMB as it is shown, see [shownSmb]
 * @param smbColor the insulin colour, for SMB
 * @param progress how far the calculation after a new reading has got, see [lightOn]
 */
internal fun DrawScope.drawRunningMode(mode: RM.Mode?, color: Color, smbState: SmbState, smbColor: Color, progress: Float = 0f) {
    if (mode != null) drawModeArrow(color, stopped = mode.isStopped(), progress = progress)
    if (smbState != SmbState.OFF) drawSmbMark(smbColor, blocked = smbState == SmbState.BLOCKED)
}

/**
 * Draws [block] in the BG circle's square of a drawing of the size of [RunningModeRing]: there the BG ring is
 * drawn, see `drawBgRing`.
 */
internal fun DrawScope.inBgCircle(block: DrawScope.() -> Unit) =
    inset(left = LEFT_UNITS * unit, top = TOP_UNITS * unit, right = EDGE_UNITS * unit, bottom = EDGE_UNITS * unit, block = block)

/**
 * The part of the BG ring to draw with this [mode]: without the arrow's place and a gap at its head and tail
 * when there is an arrow, the whole ring when the mode is unknown.
 */
internal fun bgRingArc(mode: RM.Mode?): BgRingArc = if (mode != null) BgRingArc(startAngle = BG_RING_START, sweepAngle = BG_RING_SWEEP) else BgRingArc.FULL

/**
 * The whole size of [RunningModeRing]: the BG circle of [circleSize] and the room around it, where the trend's
 * point reaches out of the circle. The arrow and SMB stay inside the circle's square.
 */
internal fun runningModeRingSize(circleSize: Dp): DpSize =
    DpSize(circleSize * (RING_WIDTH_UNITS / CIRCLE_UNITS), circleSize * (RING_HEIGHT_UNITS / CIRCLE_UNITS))

/** How far in from the left of [RunningModeRing] what is seen begins: the circle, with the arrow in its ring. */
internal fun runningModeRingVisibleStart(circleSize: Dp): Dp = circleSize * (LEFT_UNITS / CIRCLE_UNITS)

/** How far in from the right of [RunningModeRing] the circle ends: the room there is only for a trend arrow pointing right. */
internal fun runningModeRingVisibleEnd(circleSize: Dp): Dp = circleSize * (EDGE_UNITS / CIRCLE_UNITS)

/** One dash of the running-mode arrow: where it starts and how long it is in degrees, its width in units, its strength. */
internal data class ArrowDash(val startAngle: Float, val sweepAngle: Float, val width: Float, val alpha: Float)

/**
 * The dashes of the arrow, from its tail to [end]: each a little longer, thicker and stronger than the one
 * before, with smaller gaps. The first ones are faint, so the arrow's tail fades in out of the gap. A stopped
 * loop's dashes end earlier, at [PAUSE_DASHES_END], to leave room for the pause sign. Angles as in `drawArc`:
 * 0° on the right, growing clockwise.
 */
internal fun arrowDashes(end: Float = ARROW_END): List<ArrowDash> {
    val span = end - ARROW_START
    val dashes = mutableListOf<ArrowDash>()
    var angle = ARROW_START
    while (end - angle > MIN_DASH) {
        val t = (angle - ARROW_START) / span
        val dashEnd = min(angle + 3f + 5f * t, end)
        dashes += ArrowDash(startAngle = angle, sweepAngle = dashEnd - angle, width = DASH_BASE_WIDTH + DASH_GROWTH * t, alpha = 0.35f + 0.65f * t)
        angle = dashEnd + 4f - 2.5f * t
    }
    return dashes
}

/** A unit of the drawing in pixels: the circle is CIRCLE_UNITS across. */
private val DrawScope.unit: Float get() = size.width / RING_WIDTH_UNITS

/** The centre of the BG circle. */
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
    val end = if (stopped) PAUSE_DASHES_END else ARROW_END
    val span = end - ARROW_START
    for (dash in arrowDashes(end)) {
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
        // A pause sign after the dashes: two bars across the ring, longer and thicker than the ring is wide and
        // with square ends, so they read as a pause and not as ticks
        for (angle in PAUSE_ANGLES) {
            drawLine(
                color = color,
                start = pointAt(angle, PAUSE_INNER * unit),
                end = pointAt(angle, PAUSE_OUTER * unit),
                strokeWidth = PAUSE_WIDTH * unit,
                cap = StrokeCap.Butt
            )
        }
    } else {
        // The head points the way the ring runs at the end: clockwise, so up on the left side
        val headBase = pointAt(ARROW_END, radius)
        val rad = ARROW_END / 180.0 * PI
        val along = Offset(-sin(rad).toFloat(), cos(rad).toFloat())
        val across = Offset(cos(rad).toFloat(), sin(rad).toFloat())
        drawPath(
            path = Path().apply {
                val tip = headBase + along * (HEAD_LENGTH * unit)
                val left = headBase + across * (HEAD_HALF_WIDTH * unit)
                val right = headBase - across * (HEAD_HALF_WIDTH * unit)
                moveTo(tip.x, tip.y)
                lineTo(left.x, left.y)
                lineTo(right.x, right.y)
                close()
            },
            color = color
        )
    }
}

/**
 * SMB at the arrow's tail, just outside the ring: the graph's SMB triangle, pointing up. Filled when SMB can
 * run, only its outline when it is on but not allowed now.
 */
private fun DrawScope.drawSmbMark(color: Color, blocked: Boolean) {
    val center = pointAt(SMB_ANGLE, SMB_RADIUS * unit)
    val half = SMB_HALF_WIDTH * unit
    val outline = SMB_OUTLINE * unit
    // Inside its place also with the outline
    val inset = if (blocked) outline / 2 else 0f
    val path = Path().apply {
        moveTo(center.x, center.y - half + inset)
        lineTo(center.x + half - inset, center.y + half * SMB_BASE_SHARE - inset)
        lineTo(center.x - half + inset, center.y + half * SMB_BASE_SHARE - inset)
        close()
    }
    if (blocked) drawPath(path, color, style = Stroke(width = outline, join = StrokeJoin.Round))
    else drawPath(path, color)
}

private fun DrawScope.pointAt(angle: Float, radius: Float): Offset {
    val rad = angle / 180.0 * PI
    return Offset(circleCenter.x + radius * cos(rad).toFloat(), circleCenter.y + radius * sin(rad).toFloat())
}

// All sizes in units of the BG circle, which is CIRCLE_UNITS across: with the normal circle of 126 dp a unit is 1 dp.

/** The BG circle across. */
private const val CIRCLE_UNITS = 126f

/**
 * Room around the circle: the trend's point reaches 8 out of it at the top, the right and the bottom. The
 * arrow, its pause sign and SMB stay inside the circle's square, so the left gets the same room.
 */
private const val EDGE_UNITS = 8f
private const val LEFT_UNITS = EDGE_UNITS
private const val TOP_UNITS = EDGE_UNITS

/** The whole drawing: the circle and the room around it. */
private const val RING_WIDTH_UNITS = LEFT_UNITS + CIRCLE_UNITS + EDGE_UNITS
private const val RING_HEIGHT_UNITS = TOP_UNITS + CIRCLE_UNITS + EDGE_UNITS

/** The middle of the BG ring's band (8 wide, its outside on the circle's edge): the arrow is drawn in it. */
private const val ARROW_RADIUS = 59f

/** From about 8 o'clock up to 10 o'clock; the head reaches about 217°. */
private const val ARROW_START = 140f
private const val ARROW_END = 208f

/**
 * The BG ring with an arrow: from 229° round to 128°. Its round ends reach about 4° further, so there is a gap
 * of 8° at the arrow's head and tail, and the fast trend marks (60-120° and 240-300°) stay on the BG part.
 */
private const val BG_RING_START = 229f
private const val BG_RING_SWEEP = 259f

/** A last piece shorter than this is left out. */
private const val MIN_DASH = 2f

/** The first dash's width and how much the dashes grow toward the head: they hold the ring's weight there. */
private const val DASH_BASE_WIDTH = 1.5f
private const val DASH_GROWTH = 4.5f

/** The head: as long as this along the ring, this much to each side, a little wider than the ring. */
private const val HEAD_LENGTH = 9f
private const val HEAD_HALF_WIDTH = 6f

/** The pause sign: a stopped loop's dashes end here, then two bars across the ring, from inside it to outside. */
private const val PAUSE_DASHES_END = 200f
private val PAUSE_ANGLES = listOf(205f, 212.5f)
private const val PAUSE_INNER = 51.5f
private const val PAUSE_OUTER = 67f
private const val PAUSE_WIDTH = 4.5f

/** SMB: its middle at the arrow's tail, just outside the ring, about 3 from the first dash; 12 wide. */
private const val SMB_ANGLE = 145f
private const val SMB_RADIUS = 67f
private const val SMB_HALF_WIDTH = 6f

/** SMB: the base is this share of the half width under the middle, so the triangle sits on the middle. */
private const val SMB_BASE_SHARE = 0.8f
private const val SMB_OUTLINE = 1.5f

/** The light while the calculation runs: how far along the arrow it fades out, and how much thicker the lit dashes get. */
private const val LIGHT_REACH = 0.15f
private const val LIGHT_EXTRA_WIDTH = 1.5f
