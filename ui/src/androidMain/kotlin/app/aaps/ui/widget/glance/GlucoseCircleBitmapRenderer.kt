package app.aaps.ui.widget.glance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.annotation.ColorInt
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.DarkGeneralColors
import app.aaps.core.ui.compose.loopColor
import app.aaps.core.ui.compose.navigation.DarkElementColors
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.ui.compose.overview.bgRingArc
import app.aaps.ui.compose.overview.drawBgRing
import app.aaps.ui.compose.overview.drawRunningMode
import app.aaps.ui.compose.overview.inBgCircle
import app.aaps.ui.compose.overview.shownSmb
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/** Input for [GlucoseCircleBitmapRenderer]. Texts are formatted in the user's units. */
data class GlucoseCircleInput(
    val bgText: String,
    @ColorInt val bgColor: Int,
    val strikeThrough: Boolean,
    val trendArrow: TrendArrow?,
    val hasBg: Boolean,
    val deltaText: String,
    val timeAgoText: String,
    /** Drawn in the BG ring, as the overview does. */
    val runningMode: RM.Mode,
    /** SMB as the overview shows it, at the tail of the running-mode arrow. */
    val smbState: SmbState
)

/**
 * Renders the overview BG circle with the running mode in its ring (`RunningModeRing` around `BgInfoSection`) to
 * a bitmap, because Glance cannot draw arcs. The ring, the trend, the running-mode arrow and SMB are drawn by the
 * overview's own code, in the dark theme's colours. Only the texts are drawn here, in the overview's sizes.
 */
class GlucoseCircleBitmapRenderer {

    fun render(sizePx: Int, input: GlucoseCircleInput): Bitmap {
        val side = sizePx.coerceIn(MIN_PX, MAX_PX)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(canvas), Size(side.toFloat(), side.toFloat())) {
            drawRunningMode(
                mode = input.runningMode,
                color = input.runningMode.loopColor(DarkGeneralColors),
                smbState = shownSmb(input.runningMode, input.smbState),
                smbColor = DarkElementColors.insulin
            )
            inBgCircle {
                // One overview dp: the BG circle is bgCircleSize across
                val unit = size.width / AapsSpacing.bgCircleSize.value
                if (input.hasBg) {
                    drawBgRing(
                        ringArc = bgRingArc(input.runningMode),
                        color = Color(input.bgColor),
                        trend = input.trendArrow,
                        stroke = AapsSpacing.bgRingStrokeWidth.value * unit
                    )
                }
                drawTexts(drawContext.canvas.nativeCanvas, center.x, center.y, unit, input)
            }
        }
        return bitmap
    }

    private fun drawTexts(canvas: Canvas, centreX: Float, centreY: Float, unit: Float, input: GlucoseCircleInput) {
        val value = textPaint(VALUE_SP * unit, input.bgColor, bold = true).apply { isStrikeThruText = input.strikeThrough }
        if (!input.hasBg) {
            value.color = MUTED
            canvas.drawText(input.bgText, centreX, centreY - (value.ascent() + value.descent()) / 2, value)
            return
        }
        val delta = textPaint(SMALL_SP * unit, MUTED, bold = true)
        val time = textPaint(SMALL_SP * unit, MUTED, bold = false)
        val lines = listOf(input.deltaText to delta, input.bgText to value, input.timeAgoText to time).filter { it.first.isNotEmpty() }
        // Matches the overview's negative line spacing and bottom padding.
        val gap = LINE_GAP_DP * unit
        val heights = lines.map { (_, paint) -> paint.descent() - paint.ascent() }
        var top = centreY - (heights.sum() + gap * (lines.size - 1)) / 2f - LIFT_DP * unit
        lines.forEachIndexed { i, (text, paint) ->
            canvas.drawText(text, centreX, top - paint.ascent(), paint)
            top += heights[i] + gap
        }
    }

    private fun textPaint(sizePx: Float, @ColorInt colour: Int, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = colour
        textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    companion object {

        const val VALUE_SP = 50f
        const val SMALL_SP = 17f
        const val LINE_GAP_DP = -4f
        const val LIFT_DP = 2f

        /** Dark theme onSurfaceVariant. */
        @ColorInt const val MUTED = 0xFFCAC4D0.toInt()

        /** Keeps the bitmap within the RemoteViews size limit. */
        const val MAX_PX = 1024
        const val MIN_PX = 48
    }
}
