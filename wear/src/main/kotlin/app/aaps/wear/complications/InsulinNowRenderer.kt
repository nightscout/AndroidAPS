package app.aaps.wear.complications

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt
import androidx.core.graphics.createBitmap

/**
 * What [InsulinNowRenderer] draws: an icon, then [mainText], then [extraText] in its own colour, all on one line.
 *
 * @param icon a white drawable, tinted here with [iconColor]
 * @param extraText the SMB of the last loop run ("+0.40 U"), or empty
 */
data class InsulinNowLine(
    val icon: Drawable,
    @ColorInt val iconColor: Int,
    val iconAlpha: Int,
    val mainText: String,
    @ColorInt val mainColor: Int,
    val extraText: String,
    @ColorInt val extraColor: Int
)

/**
 * Draws the overview face's insulin-now line as a picture, centred. Watch Face Format cannot measure a text, so
 * it cannot put an icon right before a centred text, and it has one colour per text: the picture does both, as
 * the phone's insulin-now chip shows them. Sizes are in units of a 450 wide face.
 */
object InsulinNowRenderer {

    /** The picture's size on the face ([OverviewFace.WIDTH] wide), see `tools/overview/gen_watchface_xml.py` */
    const val WIDTH = 290f
    const val HEIGHT = 36f

    private const val ICON = 32f
    private const val TEXT = 24f
    private const val ICON_GAP = 8f
    private const val EXTRA_GAP = 7f

    /**
     * Draws [line] centred into a picture for a face [faceWidthPx] wide. A line wider than the picture is drawn
     * smaller, so nothing is cut: a long mode name in another language lost its icon and its first letters.
     */
    fun render(faceWidthPx: Int, line: InsulinNowLine): Bitmap {
        val bitmap = empty(faceWidthPx)
        val canvas = Canvas(bitmap)
        var unit = faceWidthPx / OverviewFace.WIDTH
        val main = paint(TEXT * unit, line.mainColor, bold = false)
        val extra = paint(TEXT * unit, line.extraColor, bold = true)
        fun width() = lineWidth(ICON * unit, ICON_GAP * unit, main.measureText(line.mainText), EXTRA_GAP * unit, extra.measureText(line.extraText))
        var total = width()
        val fit = fitScale(total, bitmap.width.toFloat())
        if (fit < 1f) {
            unit *= fit
            main.textSize = TEXT * unit
            extra.textSize = TEXT * unit
            total = width()
        }
        val iconPx = ICON * unit
        var x = (bitmap.width - total) / 2f
        val iconTop = (bitmap.height - iconPx) / 2f
        line.icon.mutate().apply {
            setTint(line.iconColor)
            alpha = line.iconAlpha
            setBounds(x.toInt(), iconTop.toInt(), (x + iconPx).toInt(), (iconTop + iconPx).toInt())
            draw(canvas)
        }
        x += iconPx + ICON_GAP * unit
        // Centred on the height of the digits, as the icon is: the font's room under the line would set them low
        val digits = Rect().also { main.getTextBounds("0", 0, 1, it) }
        val baseline = bitmap.height / 2f + digits.height() / 2f
        canvas.drawText(line.mainText, x, baseline, main)
        if (line.extraText.isNotEmpty()) {
            x += main.measureText(line.mainText) + EXTRA_GAP * unit
            canvas.drawText(line.extraText, x, baseline, extra)
        }
        return bitmap
    }

    /** A picture with nothing in it, for when what the loop does is not known. */
    fun empty(faceWidthPx: Int): Bitmap {
        val unit = faceWidthPx / OverviewFace.WIDTH
        return createBitmap((WIDTH * unit).toInt(), (HEIGHT * unit).toInt())
    }

    /** By how much a line [total] wide is made smaller to go into [width]: 1 when it fits. */
    internal fun fitScale(total: Float, width: Float): Float =
        if (total <= width || total <= 0f) 1f else width / total

    /** The width of the whole line: the icon, the main text and, if there is one, the extra text with its gap. */
    internal fun lineWidth(icon: Float, iconGap: Float, main: Float, extraGap: Float, extra: Float): Float =
        icon + iconGap + main + if (extra > 0f) extraGap + extra else 0f

    private fun paint(sizePx: Float, @ColorInt colour: Int, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = colour
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT
    }
}
