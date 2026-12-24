package app.aaps.ui.widget.glance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgType
import app.aaps.ui.compose.overview.graphs.IN_RANGE_AREA_ALPHA
import app.aaps.ui.compose.overview.graphs.IN_RANGE_EDGE_ALPHA
import app.aaps.ui.compose.overview.graphs.IN_RANGE_EDGE_SHARE

/**
 * Inputs for [BgGraphBitmapRenderer]. All BG values are in user units
 * (mg/dL or mmol/L), matching [BgDataPoint.value]. The low and the high mark are the limits of the
 * green in-range area, the same as in the overview graph.
 */
data class BgGraphInput(
    val bucketed: List<BgDataPoint>,
    val fromTimeMs: Long,
    val toTimeMs: Long,
    val yMinUserUnits: Double,
    val yMaxUserUnits: Double,
    val lowMarkUserUnits: Double,
    val highMarkUserUnits: Double
)

data class BgGraphColors(
    val low: Int,
    val inRange: Int,
    val high: Int
) {

    companion object {

        /**
         * The colors a widget draws BG in. They are the same values as the `widget_low`,
         * `widget_inrange` and `widget_high` resources, which have no `values-night` variant, so
         * reading them through resources could only ever return these constants.
         *
         * They are deliberately not the [app.aaps.core.ui.compose.AapsTheme] BG colors: a widget sits
         * on the launcher over unknown wallpaper, not inside the app, so it keeps one high-contrast
         * set instead of following the app's light and dark themes.
         */
        val WIDGET = BgGraphColors(
            low = 0xFFFF0000.toInt(),
            inRange = 0xFF00FF00.toInt(),
            high = 0xFFFFFF00.toInt()
        )
    }
}

/**
 * Minimal Canvas BG-graph renderer producing a transparent bitmap.
 * Draws the green in-range area and the bucketed BG dots colored by [BgRange].
 */
class BgGraphBitmapRenderer {

    fun render(widthPx: Int, heightPx: Int, input: BgGraphInput, colors: BgGraphColors): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val left = PADDING_PX
        val right = widthPx - PADDING_PX
        val top = PADDING_PX
        val bottom = heightPx - PADDING_PX
        if (right <= left || bottom <= top) return bitmap
        if (input.bucketed.isEmpty()) return bitmap

        val xSpan = (input.toTimeMs - input.fromTimeMs).coerceAtLeast(1L).toFloat()
        val ySpan = (input.yMaxUserUnits - input.yMinUserUnits).coerceAtLeast(0.001).toFloat()
        fun canvasY(value: Double): Float = bottom - ((value - input.yMinUserUnits).toFloat() / ySpan) * (bottom - top)

        drawInRangeArea(
            canvas = canvas,
            left = left.toFloat(),
            right = right.toFloat(),
            areaTop = canvasY(input.highMarkUserUnits),
            areaBottom = canvasY(input.lowMarkUserUnits),
            graphTop = top.toFloat(),
            graphBottom = bottom.toFloat(),
            color = colors.inRange
        )

        val paint = Paint().apply {
            isAntiAlias = true
            style = Paint.Style.FILL
        }

        for (p in input.bucketed) {
            if (p.type != BgType.BUCKETED) continue
            if (p.timestamp !in input.fromTimeMs..input.toTimeMs) continue
            val x = left + (p.timestamp - input.fromTimeMs).toFloat() / xSpan * (right - left)
            val y = canvasY(p.value)
            paint.color = colorForRange(p.range, colors)
            paint.alpha = if (p.filledGap) GAP_ALPHA else 255
            canvas.drawCircle(x, y, BG_RADIUS_PX, paint)
        }

        return bitmap
    }

    /**
     * The green area between the low and the high mark, under the dots. Its gradient is the same as
     * `InRangeArea` in the overview graph: stronger in the middle, a little weaker at the two edges.
     * The gradient goes over the full area, and only the part inside the graph is drawn.
     */
    private fun drawInRangeArea(
        canvas: Canvas,
        left: Float,
        right: Float,
        areaTop: Float,
        areaBottom: Float,
        graphTop: Float,
        graphBottom: Float,
        color: Int
    ) {
        if (areaBottom <= areaTop) return
        val visibleTop = areaTop.coerceIn(graphTop, graphBottom)
        val visibleBottom = areaBottom.coerceIn(graphTop, graphBottom)
        if (visibleBottom <= visibleTop) return
        val edgeColor = withAlpha(color, IN_RANGE_EDGE_ALPHA)
        val areaColor = withAlpha(color, IN_RANGE_AREA_ALPHA)
        val paint = Paint().apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, areaTop, 0f, areaBottom,
                intArrayOf(edgeColor, areaColor, areaColor, edgeColor),
                floatArrayOf(0f, IN_RANGE_EDGE_SHARE, 1f - IN_RANGE_EDGE_SHARE, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(left, visibleTop, right, visibleBottom, paint)
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb((alpha * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun colorForRange(range: BgRange, colors: BgGraphColors): Int = when (range) {
        BgRange.LOW      -> colors.low
        BgRange.IN_RANGE -> colors.inRange
        BgRange.HIGH     -> colors.high
    }

    companion object {

        private const val PADDING_PX = 4
        private const val BG_RADIUS_PX = 6.0f
        private const val GAP_ALPHA = 110
    }
}
