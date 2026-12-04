package app.aaps.plugins.source.sibionics

import android.graphics.Bitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.common.HybridBinarizer

/** Decodes a Sibionics sensor QR from a gallery image. No camera preview is used in P3. */
internal object SibionicsQrDecoder {

    fun decode(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return decode(pixels, width, height)
    }

    /** Power-of-two [android.graphics.BitmapFactory.Options.inSampleSize] that fits [maxSide]. */
    fun sampleSizeFor(width: Int, height: Int, maxSide: Int = 2048): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        while (width / sample > maxSide || height / sample > maxSide) sample *= 2
        return sample
    }

    fun decode(pixels: IntArray, width: Int, height: Int): String? = runCatching {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val source = BitmapLuminance(pixels, width, height)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)))?.text
    }.getOrNull()

    private class BitmapLuminance(
        private val pixels: IntArray,
        private val bitmapWidth: Int,
        private val bitmapHeight: Int,
    ) : LuminanceSource(bitmapWidth, bitmapHeight) {

        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = row ?: ByteArray(bitmapWidth)
            val offset = y * bitmapWidth
            for (x in 0 until width) out[x] = luminance(pixels[offset + x])
            return out
        }

        override fun getMatrix(): ByteArray {
            val out = ByteArray(bitmapWidth * bitmapHeight)
            for (i in pixels.indices) out[i] = luminance(pixels[i])
            return out
        }

        override fun isCropSupported(): Boolean = false
        override fun isRotateSupported(): Boolean = false

        private fun luminance(argb: Int): Byte {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
    }
}
