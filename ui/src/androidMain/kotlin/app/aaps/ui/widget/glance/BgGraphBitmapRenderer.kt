package app.aaps.ui.widget.glance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgRange
import app.aaps.core.interfaces.overview.graph.BgType

/**
 * Inputs for [BgGraphBitmapRenderer]. All BG values are in user units
 * (mg/dL or mmol/L), matching [BgDataPoint.value].
 */
data class BgGraphInput(
    val bucketed: List<BgDataPoint>,
    val fromTimeMs: Long,
    val toTimeMs: Long,
    val yMinUserUnits: Double,
    val yMaxUserUnits: Double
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
 * Draws only bucketed BG dots colored by [BgRange].
 *
 * A dot has the same size as in the overview graph, but it is made smaller when the widget is
 * too narrow for it, so that two dots next to each other do not overlap.
 */
class BgGraphBitmapRenderer {

    /** [density] is the screen density (pixels for each dp), used to give the dots a size in dp. */
    fun render(widthPx: Int, heightPx: Int, density: Float, input: BgGraphInput, colors: BgGraphColors): Bitmap {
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

        // The x distance between two 5-minute points. The dot must be smaller than that, or the dots overlap.
        val pointSpacingPx = BUCKET_MS / xSpan * (right - left)
        val radiusPx = minOf(BG_RADIUS_DP * density, pointSpacingPx * MAX_RADIUS_TO_SPACING)
            .coerceAtLeast(MIN_RADIUS_DP * density)

        val paint = Paint().apply {
            isAntiAlias = true
            style = Paint.Style.FILL
        }

        for (p in input.bucketed) {
            if (p.type != BgType.BUCKETED) continue
            if (p.timestamp !in input.fromTimeMs..input.toTimeMs) continue
            val x = left + (p.timestamp - input.fromTimeMs).toFloat() / xSpan * (right - left)
            val y = bottom - ((p.value - input.yMinUserUnits).toFloat() / ySpan) * (bottom - top)
            paint.color = colorForRange(p.range, colors)
            paint.alpha = if (p.filledGap) GAP_ALPHA else 255
            canvas.drawCircle(x, y, radiusPx, paint)
        }

        return bitmap
    }

    private fun colorForRange(range: BgRange, colors: BgGraphColors): Int = when (range) {
        BgRange.LOW      -> colors.low
        BgRange.IN_RANGE -> colors.inRange
        BgRange.HIGH     -> colors.high
    }

    companion object {

        private const val PADDING_PX = 4

        /** Radius of a dot, 5 dp across, the same as the dots in the overview graph. */
        private const val BG_RADIUS_DP = 2.5f

        /** Smallest radius, so that a very narrow widget still shows the dots. */
        private const val MIN_RADIUS_DP = 1.0f

        /** Largest radius as a part of the distance between two points; below 0.5 the dots do not touch. */
        private const val MAX_RADIUS_TO_SPACING = 0.45f

        /** Distance in time between two bucketed points. */
        private const val BUCKET_MS = 5 * 60 * 1000f
        private const val GAP_ALPHA = 110
    }
}
