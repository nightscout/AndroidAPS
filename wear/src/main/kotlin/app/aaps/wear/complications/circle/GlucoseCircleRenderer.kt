package app.aaps.wear.complications.circle

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.wear.complications.OverviewFace
import app.aaps.wear.interaction.actions.InsulinBlue
import app.aaps.wear.interaction.actions.LoopClosedColor
import app.aaps.wear.interaction.actions.LoopDisabledColor
import app.aaps.wear.interaction.actions.LoopDisconnectedColor
import app.aaps.wear.interaction.actions.LoopOpenColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Input for [GlucoseCircleRenderer]. The texts are formatted by the phone. The age of the reading is not here:
 * the face writes it, from a count the watch keeps, so it is right at the moment the watch wakes. An age in the
 * picture was as old as the picture.
 */
data class GlucoseCircleInput(
    val bgText: String,
    @ColorInt val bgColor: Int,
    val strikeThrough: Boolean,
    val trendArrow: TrendArrow?,
    val hasBg: Boolean,
    val deltaText: String,
    /** The running mode, drawn as the arrow in the left of the ring; null or UNKNOWN: no arrow, the ring is whole */
    val mode: LoopStatusData.LoopMode? = null,
    /** SMB as the overview shows it; drawn only in the normal closed loop */
    val smbState: SmbState = SmbState.OFF
)

/**
 * Where the trend is drawn on the ring and whether it is fast, as on the phone (`BgInfoSection`, `TrendMark`).
 * Double and triple use the same place as single and are fast; triple is drawn as double.
 */
internal data class ArcIndicator(val centerAngle: Float, val sweepAngle: Float, val fast: Boolean = false)

internal fun TrendArrow.toArcIndicator(): ArcIndicator? {
    val sweepAngle = 40f
    return when (this) {
        TrendArrow.NONE            -> null
        TrendArrow.FLAT            -> ArcIndicator(centerAngle = 0f, sweepAngle = sweepAngle)
        TrendArrow.FORTY_FIVE_UP   -> ArcIndicator(centerAngle = -45f, sweepAngle = sweepAngle)
        TrendArrow.FORTY_FIVE_DOWN -> ArcIndicator(centerAngle = 45f, sweepAngle = sweepAngle)
        TrendArrow.SINGLE_UP       -> ArcIndicator(centerAngle = -90f, sweepAngle = sweepAngle)
        TrendArrow.SINGLE_DOWN     -> ArcIndicator(centerAngle = 90f, sweepAngle = sweepAngle)
        TrendArrow.DOUBLE_UP,
        TrendArrow.TRIPLE_UP       -> ArcIndicator(centerAngle = -90f, sweepAngle = sweepAngle, fast = true)
        TrendArrow.DOUBLE_DOWN,
        TrendArrow.TRIPLE_DOWN     -> ArcIndicator(centerAngle = 90f, sweepAngle = sweepAngle, fast = true)
    }
}

/**
 * The trend of a reading as the phone sent it. Both triple arrows arrive as `"X"`, so the delta
 * decides the direction. Without a delta no arc is drawn.
 */
internal fun EventData.SingleBg.trendArrow(): TrendArrow =
    if (slopeArrow == TrendArrow.TRIPLE_UP.symbol)
        when {
            (deltaMgdl ?: 0.0) > 0.0 -> TrendArrow.TRIPLE_UP
            (deltaMgdl ?: 0.0) < 0.0 -> TrendArrow.TRIPLE_DOWN
            else                     -> TrendArrow.NONE
        }
    else TrendArrow.entries.firstOrNull { it.symbol == slopeArrow } ?: TrendArrow.NONE

/**
 * Draws the overview's BG circle into a square bitmap with a transparent background. Ported from the
 * home screen widget's `GlucoseCircleBitmapRenderer` in `:ui`, which the wear app cannot use.
 */
object GlucoseCircleRenderer {

    const val CIRCLE_DP = 126f
    const val MARGIN_DP = 12f
    const val RING_DP = 8f
    const val VALUE_SP = 50f
    const val SMALL_SP = 17f
    const val LINE_GAP_DP = -4f
    const val LIFT_DP = 2f

    /** The share of the hole inside the ring the BG value may take */
    const val VALUE_MAX_SHARE = 0.78f

    const val RING_ALPHA = (0.3f * 255).toInt()

    /** Dark theme onSurfaceVariant, as on the phone. */
    @ColorInt const val MUTED = 0xFFCAC4D0.toInt()

    /** The reading on the always-on screen is white; the line through an old one has its colour */
    @ColorInt private const val AMBIENT_READING = 0xFFFFFFFF.toInt()
    private const val AMBIENT_STRIKE_WIDTH = 4f
    private const val AMBIENT_STRIKE_OVERHANG = 5f

    fun render(sizePx: Int, input: GlucoseCircleInput): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        // One overview dp. The margin fits the arrow heads outside the ring.
        val unit = sizePx / (CIRCLE_DP + 2 * MARGIN_DP)
        val centre = sizePx / 2f

        if (input.hasBg) drawRing(canvas, centre, unit, input)
        drawTexts(canvas, centre, unit, input, withValue = true)
        return bitmap
    }

    /**
     * The ring of [render], with the trend mark, the running-mode arrow, the SMB mark and the delta: the same size
     * and places, and no reading. For the always-on screen, where the face writes the reading itself, in white.
     *
     * An old reading ([GlucoseCircleInput.strikeThrough]) gets a line through it, as in the awake circle. The face
     * cannot change how it writes the reading, so the line is in this picture, at the place of [GlucoseCircleInput.bgText]
     * in the face.
     */
    fun renderRing(sizePx: Int, input: GlucoseCircleInput): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        if (!input.hasBg) return bitmap
        val canvas = Canvas(bitmap)
        val unit = sizePx / (CIRCLE_DP + 2 * MARGIN_DP)
        drawRing(canvas, sizePx / 2f, unit, input)
        drawTexts(canvas, sizePx / 2f, unit, input, withValue = false)
        if (input.strikeThrough) drawAmbientStrike(canvas, sizePx, input.bgText)
        return bitmap
    }

    /** The line through the reading the face writes on the always-on screen, see [OverviewFace] for its place. */
    private fun drawAmbientStrike(canvas: Canvas, sizePx: Int, reading: String) {
        // One unit of the face, which is [OverviewFace.WIDTH] wide: the circle slot is SLOT_WIDTH of them
        val unit = sizePx / GlucoseCircleComplication.SLOT_WIDTH
        val text = textPaint(ambientReadingSize(reading) * unit, AMBIENT_READING, bold = true)
        val half = text.measureText(reading) / 2f + AMBIENT_STRIKE_OVERHANG * unit
        val y = OverviewFace.AMBIENT_READING_MIDDLE_Y * unit
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AMBIENT_READING
            strokeWidth = AMBIENT_STRIKE_WIDTH * unit
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(sizePx / 2f - half, y, sizePx / 2f + half, y, line)
    }

    /** The font size the face uses for [reading] on the always-on screen, in units of the face */
    internal fun ambientReadingSize(reading: String): Float =
        if (reading.length <= OverviewFace.AMBIENT_READING_SHORT_MAX_LENGTH) OverviewFace.AMBIENT_READING_SHORT_SIZE
        else OverviewFace.AMBIENT_READING_LONG_SIZE

    private fun drawRing(canvas: Canvas, centre: Float, unit: Float, input: GlucoseCircleInput) {
        val stroke = RING_DP * unit
        val radius = (CIRCLE_DP * unit - stroke) / 2f
        val oval = oval(centre, radius)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = ColorUtils.setAlphaComponent(input.bgColor, RING_ALPHA)
        }
        val arrow = input.mode.arrow()
        if (arrow == null) canvas.drawArc(oval, 0f, 360f, false, ring)
        else canvas.drawArc(oval, RunningModeArrow.BG_RING_START, RunningModeArrow.BG_RING_SWEEP, false, ring)
        if (arrow != null) RunningModeArrow.draw(canvas, centre, unit, arrow)
        if (arrow != null && input.mode == LoopStatusData.LoopMode.CLOSED && input.smbState != SmbState.OFF)
            RunningModeArrow.drawSmb(canvas, centre, unit, blocked = input.smbState == SmbState.BLOCKED)

        val indicator = input.trendArrow?.toArcIndicator() ?: return
        TrendMark.draw(canvas, indicator, input.bgColor, centre, radius, stroke)
    }

    /** The widest the BG value may be: a share of the hole inside the ring, so it does not touch it */
    internal fun valueMaxWidth(unit: Float): Float = (CIRCLE_DP - 2 * RING_DP) * VALUE_MAX_SHARE * unit

    /**
     * The delta and, with [withValue], the reading under it: the first two of the overview's three lines. The third
     * line is the age, which the face writes (see [GlucoseCircleInput]). It keeps its room here, and the lines do
     * not move with what they hold, so the face can write the age at one fixed place: `AGE_Y` in the generator.
     */
    private fun drawTexts(canvas: Canvas, centre: Float, unit: Float, input: GlucoseCircleInput, withValue: Boolean) {
        val value = textPaint(VALUE_SP * unit, input.bgColor, bold = true).apply { isStrikeThruText = input.strikeThrough }
        val valueHeight = value.descent() - value.ascent()
        // A long value, as 10.4 in mmol/L, shrinks so it stays clear of the ring, as the phone's scaleToFit does
        val widest = valueMaxWidth(unit)
        val width = value.measureText(input.bgText)
        if (width > widest) value.textSize *= widest / width
        if (!input.hasBg) {
            if (withValue) canvas.drawText(input.bgText, centre, centre - (value.ascent() + value.descent()) / 2, value.also { it.color = MUTED })
            return
        }
        val small = textPaint(SMALL_SP * unit, MUTED, bold = true)
        val smallHeight = small.descent() - small.ascent()
        // Matches the overview's negative line spacing and bottom padding.
        val gap = LINE_GAP_DP * unit
        val top = centre - (2 * smallHeight + valueHeight + 2 * gap) / 2f - LIFT_DP * unit
        if (input.deltaText.isNotEmpty()) canvas.drawText(input.deltaText, centre, top - small.ascent(), small)
        // A value that shrank stays in the middle of its line
        val valueMiddle = top + smallHeight + gap + valueHeight / 2f
        if (withValue) canvas.drawText(input.bgText, centre, valueMiddle - (value.ascent() + value.descent()) / 2f, value)
    }

    private fun textPaint(sizePx: Float, @ColorInt colour: Int, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = colour
        textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

/** How the running mode is drawn: its colour and whether the loop is stopped (a pause sign instead of the head). */
internal data class ModeArrow(@ColorInt val color: Int, val stopped: Boolean)

/**
 * The running mode as the overview draws it, in the dark theme's colours (`StateColors.loopColor`). Null for an
 * unknown mode, as from an older phone: then there is no arrow and the ring is whole.
 *
 * Low glucose suspend and superbolus have the phone's colours here, not the wear app's own: the ring is the
 * phone's picture. The other colours are the same on both.
 */
internal fun LoopStatusData.LoopMode?.arrow(): ModeArrow? = when (this) {
    LoopStatusData.LoopMode.CLOSED         -> ModeArrow(LoopClosedColor.toArgb(), stopped = false)
    LoopStatusData.LoopMode.OPEN           -> ModeArrow(LoopOpenColor.toArgb(), stopped = false)
    LoopStatusData.LoopMode.LGS            -> ModeArrow(0xFFE59AE8.toInt(), stopped = false)
    LoopStatusData.LoopMode.SUPERBOLUS     -> ModeArrow(0xFFFB8C00.toInt(), stopped = false)
    LoopStatusData.LoopMode.DISCONNECTED   -> ModeArrow(LoopDisconnectedColor.toArgb(), stopped = true)
    LoopStatusData.LoopMode.DISABLED,
    LoopStatusData.LoopMode.SUSPENDED,
    LoopStatusData.LoopMode.PUMP_SUSPENDED,
    LoopStatusData.LoopMode.DST_SUSPENDED  -> ModeArrow(LoopDisabledColor.toArgb(), stopped = true)
    LoopStatusData.LoopMode.UNKNOWN, null  -> null
}

/**
 * The running-mode arrow, the pause sign and the SMB mark of the overview's `RunningModeRing`, with the same sizes
 * in units of the BG circle (126 across). Ported, as the wear app cannot use `:ui`: keep the two in step.
 * Angles as in `drawArc`: 0° on the right, growing clockwise.
 */
internal object RunningModeArrow {

    const val BG_RING_START = 229f
    const val BG_RING_SWEEP = 259f

    private const val ARROW_RADIUS = 59f
    private const val ARROW_START = 140f
    private const val ARROW_END = 208f
    private const val MIN_DASH = 2f
    private const val DASH_BASE_WIDTH = 1.5f
    private const val DASH_GROWTH = 4.5f
    private const val HEAD_LENGTH = 9f
    private const val HEAD_HALF_WIDTH = 6f
    private const val PAUSE_DASHES_END = 200f
    private val PAUSE_ANGLES = listOf(205f, 212.5f)
    private const val PAUSE_INNER = 51.5f
    private const val PAUSE_OUTER = 67f
    private const val PAUSE_WIDTH = 4.5f
    private const val SMB_ANGLE = 145f
    private const val SMB_RADIUS = 67f
    private const val SMB_HALF_WIDTH = 6f
    private const val SMB_BASE_SHARE = 0.8f
    private const val SMB_OUTLINE = 1.5f

    /** The insulin colour of the dark theme, as the overview's SMB mark */
    @ColorInt private val SMB_COLOR = InsulinBlue.toArgb()

    /** One dash of the arrow: its start and length in degrees, its width in units, its strength. */
    internal data class Dash(val startAngle: Float, val sweepAngle: Float, val width: Float, val alpha: Float)

    /** Each dash a little longer, thicker and stronger than the one before, so the tail fades in. */
    internal fun dashes(end: Float = ARROW_END): List<Dash> {
        val span = end - ARROW_START
        val dashes = mutableListOf<Dash>()
        var angle = ARROW_START
        while (end - angle > MIN_DASH) {
            val t = (angle - ARROW_START) / span
            val dashEnd = min(angle + 3f + 5f * t, end)
            dashes += Dash(startAngle = angle, sweepAngle = dashEnd - angle, width = DASH_BASE_WIDTH + DASH_GROWTH * t, alpha = 0.35f + 0.65f * t)
            angle = dashEnd + 4f - 2.5f * t
        }
        return dashes
    }

    fun draw(canvas: Canvas, centre: Float, unit: Float, arrow: ModeArrow) {
        val radius = ARROW_RADIUS * unit
        val oval = oval(centre, radius)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        for (dash in dashes(if (arrow.stopped) PAUSE_DASHES_END else ARROW_END)) {
            paint.color = ColorUtils.setAlphaComponent(arrow.color, (dash.alpha * 255).toInt())
            paint.strokeWidth = dash.width * unit
            canvas.drawArc(oval, dash.startAngle, dash.sweepAngle, false, paint)
        }
        if (arrow.stopped) {
            // Two bars across the ring with square ends, so they read as a pause and not as ticks
            paint.color = arrow.color
            paint.strokeWidth = PAUSE_WIDTH * unit
            paint.strokeCap = Paint.Cap.BUTT
            for (angle in PAUSE_ANGLES) {
                val (x1, y1) = pointAt(centre, angle, PAUSE_INNER * unit)
                val (x2, y2) = pointAt(centre, angle, PAUSE_OUTER * unit)
                canvas.drawLine(x1, y1, x2, y2, paint)
            }
        } else {
            // The head points the way the ring runs at the end: clockwise, so up on the left side
            val (bx, by) = pointAt(centre, ARROW_END, radius)
            val rad = ARROW_END / 180.0 * PI
            val alongX = -sin(rad).toFloat()
            val alongY = cos(rad).toFloat()
            val acrossX = cos(rad).toFloat()
            val acrossY = sin(rad).toFloat()
            val head = Path().apply {
                moveTo(bx + alongX * HEAD_LENGTH * unit, by + alongY * HEAD_LENGTH * unit)
                lineTo(bx + acrossX * HEAD_HALF_WIDTH * unit, by + acrossY * HEAD_HALF_WIDTH * unit)
                lineTo(bx - acrossX * HEAD_HALF_WIDTH * unit, by - acrossY * HEAD_HALF_WIDTH * unit)
                close()
            }
            canvas.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = arrow.color })
        }
    }

    /** SMB at the arrow's tail, just outside the ring, pointing up: filled when SMB can run, else only its outline. */
    fun drawSmb(canvas: Canvas, centre: Float, unit: Float, blocked: Boolean) {
        val (cx, cy) = pointAt(centre, SMB_ANGLE, SMB_RADIUS * unit)
        val half = SMB_HALF_WIDTH * unit
        val outline = SMB_OUTLINE * unit
        val inset = if (blocked) outline / 2 else 0f
        val path = Path().apply {
            moveTo(cx, cy - half + inset)
            lineTo(cx + half - inset, cy + half * SMB_BASE_SHARE - inset)
            lineTo(cx - half + inset, cy + half * SMB_BASE_SHARE - inset)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SMB_COLOR
            if (blocked) {
                style = Paint.Style.STROKE
                strokeWidth = outline
                strokeJoin = Paint.Join.ROUND
            } else style = Paint.Style.FILL
        }
        canvas.drawPath(path, paint)
    }

}

/**
 * The trend on the BG ring, as the phone's `TrendMark` draws it: a bright piece of the ring, and the ring itself
 * rises to a point there. The outline has only curves that leave the ring smoothly. Fast (double or triple): the
 * piece is split in two thin lines along the ring, half as long again, with a point a little larger. Ported, as
 * the wear app cannot use `:ui`: keep the two in step.
 */
internal object TrendMark {

    private const val FAST_LENGTH = 1.5f
    private const val FAST_POINT = 1.25f
    private const val FAST_LINE_WIDTH = 3f / 8f
    private const val FAST_LINE_OFFSET = 5f / 16f
    private const val FAST_LINE_GAP = 2f / 8f
    private const val SEAM_OVERLAP = 1f / 4f

    /**
     * @param radius the middle of the ring's band
     * @param stroke the width of the ring's band
     */
    fun draw(canvas: Canvas, indicator: ArcIndicator, @ColorInt color: Int, centre: Float, radius: Float, stroke: Float) {
        val angle = indicator.centerAngle
        val outer = radius + stroke / 2
        val tip = outer + stroke
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        if (indicator.fast) {
            val half = indicator.sweepAngle * FAST_LENGTH / 2
            // The two lines: the band split along its middle, the dim ring shows between them
            line.strokeWidth = stroke * FAST_LINE_WIDTH
            for (lineRadius in listOf(radius - stroke * FAST_LINE_OFFSET, radius + stroke * FAST_LINE_OFFSET))
                canvas.drawArc(oval(centre, lineRadius), angle - half, 2 * half, false, line)
            // The point stands on the outer line
            canvas.drawPath(pointPath(centre, angle, indicator.sweepAngle * FAST_POINT / 2, outer, tip, base = radius + stroke * FAST_LINE_GAP / 2), fill)
        } else {
            val half = indicator.sweepAngle / 2
            line.strokeWidth = stroke
            canvas.drawArc(oval(centre, radius), angle - half, 2 * half, false, line)
            // A little into the band, so no thin seam shows between the two shapes
            canvas.drawPath(pointPath(centre, angle, half, outer, tip, base = outer - stroke * SEAM_OVERLAP), fill)
        }
    }

    /**
     * The point: two arcs that leave the circle of [from] radius at [half]° on each side of [angle] and meet at
     * [tip] from the centre, closed by an arc at [base] under it. The sides bulge outward a little.
     */
    private fun pointPath(centre: Float, angle: Float, half: Float, from: Float, tip: Float, base: Float): Path {
        val halfRad = half / 180.0 * PI
        val side = abs(from + (tip * tip - from * from) / (2 * from - 2 * tip * cos(halfRad))).toFloat()
        val leave = pointAt(centre, angle - half, from)
        val tipPoint = pointAt(centre, angle, tip)
        val back = pointAt(centre, angle + half, from)
        val baseEnd = pointAt(centre, angle + half, base)
        return Path().apply {
            moveTo(leave.first, leave.second)
            clockwiseArcTo(leave, tipPoint, side)
            clockwiseArcTo(tipPoint, back, side)
            lineTo(baseEnd.first, baseEnd.second)
            arcTo(oval(centre, base), angle + half, -2 * half, false)
            close()
        }
    }

    /** The short arc from [from] (the current point) to [to] of a circle of [radius], going clockwise, as SVG. */
    private fun Path.clockwiseArcTo(from: Pair<Float, Float>, to: Pair<Float, Float>, radius: Float) {
        val hx = (to.first - from.first) / 2f
        val hy = (to.second - from.second) / 2f
        val halfLength = sqrt(hx * hx + hy * hy)
        val r = max(radius, halfLength)
        // The centre is to the right of the way from one point to the other, at the distance that gives the radius
        val k = sqrt(max(0f, r * r / (halfLength * halfLength) - 1f))
        val cx = from.first + hx - hy * k
        val cy = from.second + hy + hx * k
        val start = degreesTo(cx, cy, from)
        val sweep = (degreesTo(cx, cy, to) - start + 360f) % 360f
        arcTo(RectF(cx - r, cy - r, cx + r, cy + r), start, sweep, false)
    }

    private fun degreesTo(cx: Float, cy: Float, to: Pair<Float, Float>): Float =
        (atan2((to.second - cy).toDouble(), (to.first - cx).toDouble()) * 180.0 / PI).toFloat()
}

/** The square around a circle with its middle at ([centre], [centre]) */
private fun oval(centre: Float, radius: Float) = RectF(centre - radius, centre - radius, centre + radius, centre + radius)

/** The point [distance] from ([centre], [centre]) at [angle] degrees, clockwise from 3 o'clock */
private fun pointAt(centre: Float, angle: Float, distance: Float): Pair<Float, Float> {
    val rad = angle / 180.0 * PI
    return Pair(centre + distance * cos(rad).toFloat(), centre + distance * sin(rad).toFloat())
}
