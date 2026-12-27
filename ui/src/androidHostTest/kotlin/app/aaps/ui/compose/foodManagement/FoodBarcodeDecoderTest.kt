package app.aaps.ui.compose.foodManagement

import com.google.common.truth.Truth.assertThat
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import org.junit.jupiter.api.Test

class FoodBarcodeDecoderTest {

    private val decoder = FoodBarcodeDecoder()

    @Test
    fun decodesEan13() {
        assertThat(decoder.decode(luminanceSource("5901234123457", BarcodeFormat.EAN_13)))
            .isEqualTo("5901234123457")
    }

    @Test
    fun prefersEan13WhenAnEan8CodeIsNearTheCenter() {
        assertThat(decoder.decode(sourceWithEan8NearCenterAndEan13Below()))
            .isEqualTo("5901234123457")
    }

    @Test
    fun decodesEan8WhenNoEan13IsPresent() {
        assertThat(decoder.decode(luminanceSource("96385074", BarcodeFormat.EAN_8)))
            .isEqualTo("96385074")
    }

    @Test
    fun normalizesUpcAToEan13() {
        assertThat(decoder.decode(luminanceSource("036000291452", BarcodeFormat.UPC_A)))
            .isEqualTo("0036000291452")
    }

    @Test
    fun decodesInvertedBarcode() {
        assertThat(decoder.decode(luminanceSource("5901234123457", BarcodeFormat.EAN_13, inverted = true)))
            .isEqualTo("5901234123457")
    }

    @Test
    fun waitsForThreeMatchingFramesBeforeAcceptingBarcode() {
        val stabilizer = BarcodeScanStabilizer()

        assertThat(stabilizer.accept("07778162")).isNull()
        assertThat(stabilizer.accept("07778162")).isNull()
        assertThat(stabilizer.accept("07778162")).isEqualTo("07778162")
        assertThat(stabilizer.accept("7622210449283")).isNull()
    }

    @Test
    fun resetsBarcodeCandidateAfterAnUnreadableFrame() {
        val stabilizer = BarcodeScanStabilizer()

        assertThat(stabilizer.accept("07778162")).isNull()
        assertThat(stabilizer.accept(null)).isNull()
        assertThat(stabilizer.accept("07778162")).isNull()
    }

    private fun sourceWithEan8NearCenterAndEan13Below(): PlanarYUVLuminanceSource {
        val width = 640
        val height = 360
        val pixels = ByteArray(width * height) { 0xFF.toByte() }
        drawBarcode(pixels, width, MultiFormatWriter().encode("96385074", BarcodeFormat.EAN_8, width, 120), 120)
        drawBarcode(pixels, width, MultiFormatWriter().encode("5901234123457", BarcodeFormat.EAN_13, width, 120), 240)
        return PlanarYUVLuminanceSource(pixels, width, height, 0, 0, width, height, false)
    }

    private fun drawBarcode(pixels: ByteArray, width: Int, matrix: BitMatrix, top: Int) {
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) pixels[(top + y) * width + x] = 0.toByte()
            }
        }
    }

    private fun luminanceSource(
        contents: String,
        format: BarcodeFormat,
        inverted: Boolean = false,
    ): PlanarYUVLuminanceSource {
        val matrix = MultiFormatWriter().encode(contents, format, 640, 120)
        val pixels = ByteArray(matrix.width * matrix.height) { index ->
            val isBar = matrix[index % matrix.width, index / matrix.width]
            val isBlack = if (inverted) !isBar else isBar
            if (isBlack) 0.toByte() else 0xFF.toByte()
        }
        return PlanarYUVLuminanceSource(pixels, matrix.width, matrix.height, 0, 0, matrix.width, matrix.height, false)
    }
}
