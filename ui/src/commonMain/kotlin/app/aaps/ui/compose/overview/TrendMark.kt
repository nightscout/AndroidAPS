package app.aaps.ui.compose.overview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The trend on the BG ring, at the trend's angle: a bright piece of the ring, and the ring itself rises to a
 * point there. The outline has only curves that leave the ring smoothly, so nothing straight lies across the
 * round ring. The piece is [ArcIndicator.sweepAngle] long and the point reaches one ring width out of it.
 *
 * Fast (double or triple, at the same place as single): the bright piece is split in two thin lines along the
 * ring, half as long again, like the double line of ⇒, with a point a little larger. Longer so that fast is
 * told even alone, without the normal mark beside it; not longer, so that rising fast stays clear of the head
 * of the running-mode arrow at the top left of the ring (see [RunningModeRing]).
 *
 * @param center the centre of the ring
 * @param radius the middle of the ring's band
 * @param stroke the width of the ring's band
 */
internal fun DrawScope.drawTrendMark(indicator: ArcIndicator, color: Color, center: Offset, radius: Float, stroke: Float) {
    val angle = indicator.centerAngle
    val outer = radius + stroke / 2
    val tip = outer + stroke
    if (indicator.fast) {
        val half = indicator.sweepAngle * FAST_LENGTH / 2
        // The two lines: the band split along its middle, the dim ring shows between them
        for (lineRadius in listOf(radius - stroke * FAST_LINE_OFFSET, radius + stroke * FAST_LINE_OFFSET)) {
            drawArc(
                color = color,
                startAngle = angle - half,
                sweepAngle = 2 * half,
                useCenter = false,
                topLeft = Offset(center.x - lineRadius, center.y - lineRadius),
                size = Size(2 * lineRadius, 2 * lineRadius),
                style = Stroke(width = stroke * FAST_LINE_WIDTH, cap = StrokeCap.Round)
            )
        }
        // The point stands on the outer line
        drawPath(pointPath(center, angle, indicator.sweepAngle * FAST_POINT / 2, outer, tip, base = radius + stroke * FAST_LINE_GAP / 2), color)
    } else {
        val half = indicator.sweepAngle / 2
        drawArc(
            color = color,
            startAngle = angle - half,
            sweepAngle = 2 * half,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(2 * radius, 2 * radius),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        // A little into the band, so no thin seam shows between the two shapes
        drawPath(pointPath(center, angle, half, outer, tip, base = outer - stroke * SEAM_OVERLAP), color)
    }
}

/**
 * The point: two arcs that leave the circle of [from] radius at [half]° on each side of [angle] and meet at
 * [tip] from the centre, closed by an arc at [base] under it. The sides bulge outward a little: each is the
 * short arc, clockwise, of a circle as large as the one through the tip that touches the ring where the side
 * leaves it. With a wide point (40° each side) the side then leaves the ring without a corner; a narrow one
 * would need that circle on the inside, so only its size is taken, as the drafts drew it.
 */
private fun pointPath(center: Offset, angle: Float, half: Float, from: Float, tip: Float, base: Float): Path {
    val halfRad = half / 180.0 * PI
    val side = abs(from + (tip * tip - from * from) / (2 * from - 2 * tip * cos(halfRad))).toFloat()
    val leave = pointAt(center, angle - half, from)
    val tipPoint = pointAt(center, angle, tip)
    val back = pointAt(center, angle + half, from)
    val baseEnd = pointAt(center, angle + half, base)
    return Path().apply {
        moveTo(leave.x, leave.y)
        clockwiseArcTo(leave, tipPoint, side)
        clockwiseArcTo(tipPoint, back, side)
        lineTo(baseEnd.x, baseEnd.y)
        arcTo(Rect(center, base), angle + half, -2 * half, forceMoveTo = false)
        close()
    }
}

/**
 * The short arc from [from] (the current point) to [to] of a circle of [radius], going clockwise: an SVG arc
 * with large-arc 0 and sweep 1. A radius too small for the two points is made just large enough, as SVG does.
 */
private fun Path.clockwiseArcTo(from: Offset, to: Offset, radius: Float) {
    val halfChord = (to - from) / 2f
    val halfLength = halfChord.getDistance()
    val r = max(radius, halfLength)
    // The centre is to the right of the way from one point to the other, at the distance that gives the radius
    val k = sqrt(max(0f, r * r / (halfLength * halfLength) - 1f))
    val arcCenter = from + halfChord + Offset(-halfChord.y, halfChord.x) * k
    val start = degreesTo(arcCenter, from)
    val sweep = (degreesTo(arcCenter, to) - start + 360f) % 360f
    arcTo(Rect(arcCenter, r), start, sweep, forceMoveTo = false)
}

/** The point [distance] from [center] at [angle] degrees, 0° on the right, growing clockwise. */
private fun pointAt(center: Offset, angle: Float, distance: Float): Offset {
    val rad = angle / 180.0 * PI
    return Offset(center.x + distance * cos(rad).toFloat(), center.y + distance * sin(rad).toFloat())
}

/** The angle of [to] seen from [from], in degrees as [pointAt] uses them. */
private fun degreesTo(from: Offset, to: Offset): Float = (atan2((to.y - from.y).toDouble(), (to.x - from.x).toDouble()) * 180.0 / PI).toFloat()

/** Fast: the two lines are this many times as long as the normal bright piece: 60° for its 40°. */
private const val FAST_LENGTH = 1.5f

/** Fast: the point is this share of the normal piece wide, a little larger than the normal point (1). */
private const val FAST_POINT = 1.25f

/** Fast: each line is this share of the ring's width, their middles this far from the band's middle. */
private const val FAST_LINE_WIDTH = 3f / 8f
private const val FAST_LINE_OFFSET = 5f / 16f

/** Fast: the dim gap between the two lines, as a share of the ring's width; the point closes in it. */
private const val FAST_LINE_GAP = 2f / 8f

/** How far the point reaches back into the band, as a share of the ring's width. */
private const val SEAM_OVERLAP = 1f / 4f
