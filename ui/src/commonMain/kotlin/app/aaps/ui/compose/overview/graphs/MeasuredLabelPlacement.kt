package app.aaps.ui.compose.overview.graphs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * One measured glucose value (calibration, BG check) that wants its value written at its icon.
 * [icon] is the centre of the icon and [textSize] the size of the text, both in canvas pixels.
 */
internal class MeasuredLabel(val icon: Offset, val textSize: Size)

/**
 * Where the value of each measured glucose marker is written, in canvas pixels. A pure function, no
 * Vico, so it can be tested on every platform.
 *
 * The places are tried in this order: right of the icon, left of it, above it, below it. A place is
 * free when it is inside [bounds], covers nothing in [taken], covers no label placed before it, and
 * keeps [air] to the icon of every other measured value. Without the last rule the value of one
 * marker was written over the icon of the next one, and two values close in time ended up crossed:
 * each one nearer to the other's icon than to its own.
 *
 * With that rule the left one of two close values is written on its left and the right one on its
 * right, and the middle one of three goes above or below.
 *
 * @param labels the markers, in the order they are placed: an earlier one keeps its place
 * @param iconSize width and height of the icon
 * @param air space between a label and an icon, its own or another one
 * @return for each of [labels] the box of its text, or null when no place is free and it is not drawn
 */
internal fun measuredLabelBoxes(
    labels: List<MeasuredLabel>,
    iconSize: Float,
    air: Float,
    bounds: Rect,
    taken: List<Rect>
): List<Rect?> {
    // From the centre of an icon to where a label may start. The icon boxes use the same number, so
    // a label above one icon only touches the box of a neighbour at the same height, it does not
    // overlap it.
    val offset = iconSize / 2 + air
    // Each label tries the places in MEASURED_LABEL_SIDES, at offset from the centre of its icon
    val iconBoxes = labels.map { Rect(it.icon.x - offset, it.icon.y - offset, it.icon.x + offset, it.icon.y + offset) }
    val placed = taken.toMutableList()
    return labels.mapIndexed { index, label ->
        val half = iconSize / 2
        val candidates = MEASURED_LABEL_SIDES.map { side -> labelBox(side, label.icon, half, half, air, label.textSize) }
        candidates.firstOrNull { box ->
            box.isInside(bounds) &&
                placed.none { it.overlaps(box) } &&
                iconBoxes.withIndex().none { (other, iconBox) -> other != index && iconBox.overlaps(box) }
        }?.also { placed += it }
    }
}

/** A place for a label, around its icon or marker. */
internal enum class LabelSide { RIGHT, LEFT, ABOVE, BELOW }

/** The order in which the value of a measured glucose marker tries the places around its icon. */
private val MEASURED_LABEL_SIDES = listOf(LabelSide.RIGHT, LabelSide.LEFT, LabelSide.ABOVE, LabelSide.BELOW)

/**
 * The box of a text of [textSize] on [side] of a shape centred on [center], in canvas pixels. Beside
 * the shape the text is centred on its height, above or below it the text is centred on its width.
 *
 * @param halfWidth half the width of the shape
 * @param halfHeight half the height of the shape
 * @param gap space between the shape and the text
 */
internal fun labelBox(side: LabelSide, center: Offset, halfWidth: Float, halfHeight: Float, gap: Float, textSize: Size): Rect {
    val x = center.x
    val y = center.y
    val width = textSize.width
    val height = textSize.height
    return when (side) {
        LabelSide.RIGHT -> Rect(x + halfWidth + gap, y - height / 2, x + halfWidth + gap + width, y + height / 2)
        LabelSide.LEFT  -> Rect(x - halfWidth - gap - width, y - height / 2, x - halfWidth - gap, y + height / 2)
        LabelSide.ABOVE -> Rect(x - width / 2, y - halfHeight - gap - height, x + width / 2, y - halfHeight - gap)
        LabelSide.BELOW -> Rect(x - width / 2, y + halfHeight + gap, x + width / 2, y + halfHeight + gap + height)
    }
}

/** The amount of a treatment marker and the place it was given, see [treatmentLabelPlace]. */
internal class TreatmentLabelPlace(val box: Rect, val side: LabelSide)

/**
 * Where the amount of a treatment marker (bolus, carbs) is written, in canvas pixels. A pure function,
 * no Vico, so it can be tested on every platform.
 *
 * First on the far side of the marker from the reading: above a bolus, below carbs. There it is tried
 * with [air] to the marker, then right against it: the text has some air of its own, and close to its
 * marker is better than not drawn. This place may cover other markers, as it always did.
 *
 * When that does not fit (a bolus at the top of the graph, carbs at the bottom), right of the marker,
 * then left of it, at the height of its middle: on the right the text starts [air] after the triangle,
 * on the left it ends [air] before it. When the text, higher than the triangle, stands out of the top
 * or the bottom of [bounds], it is moved inside. A place beside the marker must not come nearer than
 * [air] to any marker in [others]. Without that rule the amount beside one marker stood on the next
 * one and was read as its amount, the reason it was removed before. The same rule keeps the values of
 * close BG checks apart, see [measuredLabelBoxes].
 *
 * @param marker the box of the triangle as it is drawn, not the larger box Vico draws it in
 * @param above true for a bolus (amount above its marker), false for carbs (amount below it)
 * @param bounds the place must be inside it
 * @param taken boxes already drawn: the amounts placed before and the corner under the edit button
 * @param others the boxes of the other markers in view
 * @return the box and the side of the amount, or null when no place is free and it is not drawn
 */
internal fun treatmentLabelPlace(
    marker: Rect,
    textSize: Size,
    above: Boolean,
    air: Float,
    bounds: Rect,
    taken: List<Rect>,
    others: List<Rect>
): TreatmentLabelPlace? {
    val halfWidth = marker.width / 2
    val halfHeight = marker.height / 2
    fun isFree(box: Rect) = box.isInside(bounds) && taken.none { it.overlaps(box) }
    val farSide = if (above) LabelSide.ABOVE else LabelSide.BELOW
    for (gap in floatArrayOf(air, 0f)) {
        val box = labelBox(farSide, marker.center, halfWidth, halfHeight, gap, textSize)
        if (isFree(box)) return TreatmentLabelPlace(box, farSide)
    }
    val otherBoxes = others.map { Rect(it.left - air, it.top - air, it.right + air, it.bottom + air) }
    for (side in listOf(LabelSide.RIGHT, LabelSide.LEFT)) {
        val box = labelBox(side, marker.center, halfWidth, halfHeight, air, textSize).shiftedInside(bounds)
        if (isFree(box) && otherBoxes.none { it.overlaps(box) }) return TreatmentLabelPlace(box, side)
    }
    return null
}

/**
 * This box moved up or down just enough to be inside [bounds] from top to bottom. The text of an
 * amount is higher than its triangle, so beside a marker at the top of the graph it would stand out
 * by a few pixels and be left out, while the place beside the triangle is free.
 */
private fun Rect.shiftedInside(bounds: Rect): Rect = when {
    height > bounds.height -> this
    top < bounds.top       -> translate(0f, bounds.top - top)
    bottom > bounds.bottom -> translate(0f, bounds.bottom - bottom)
    else                   -> this
}

private fun Rect.isInside(bounds: Rect): Boolean =
    left >= bounds.left && right <= bounds.right && top >= bounds.top && bottom <= bounds.bottom
