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
    val iconBoxes = labels.map { Rect(it.icon.x - offset, it.icon.y - offset, it.icon.x + offset, it.icon.y + offset) }
    val placed = taken.toMutableList()
    return labels.mapIndexed { index, label ->
        val x = label.icon.x
        val y = label.icon.y
        val width = label.textSize.width
        val height = label.textSize.height
        val candidates = listOf(
            Rect(x + offset, y - height / 2, x + offset + width, y + height / 2),
            Rect(x - offset - width, y - height / 2, x - offset, y + height / 2),
            Rect(x - width / 2, y - offset - height, x + width / 2, y - offset),
            Rect(x - width / 2, y + offset, x + width / 2, y + offset + height)
        )
        candidates.firstOrNull { box ->
            box.left >= bounds.left && box.right <= bounds.right &&
                box.top >= bounds.top && box.bottom <= bounds.bottom &&
                placed.none { it.overlaps(box) } &&
                iconBoxes.withIndex().none { (other, iconBox) -> other != index && iconBox.overlaps(box) }
        }?.also { placed += it }
    }
}
