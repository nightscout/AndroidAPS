package app.aaps.plugins.dexcomg7.compose

import com.google.common.truth.Truth.assertThat
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import org.junit.jupiter.api.Test

class CameraApplicatorScannerTest {

    @Test
    fun pixel9aZoomRangeDefaultsTo2xAndFloorsPinchAt1x() {
        assertThat(minPinchZoom(minZoomRatio = 0.55f, maxZoomRatio = 8.0f)).isEqualTo(1.0f)
        assertThat(defaultZoomRatio(minZoomRatio = 0.55f, maxZoomRatio = 8.0f)).isEqualTo(2.0f)
    }

    @Test
    fun zoomHelpersClampToDeviceCapabilities() {
        assertThat(minPinchZoom(minZoomRatio = 1.0f, maxZoomRatio = 4.0f)).isEqualTo(1.0f)
        assertThat(defaultZoomRatio(minZoomRatio = 1.0f, maxZoomRatio = 4.0f)).isEqualTo(2.0f)

        assertThat(defaultZoomRatio(minZoomRatio = 1.0f, maxZoomRatio = 1.5f)).isEqualTo(1.5f)
        assertThat(defaultZoomRatio(minZoomRatio = 1.0f, maxZoomRatio = 1.0f)).isEqualTo(1.0f)
        assertThat(minPinchZoom(minZoomRatio = 1.2f, maxZoomRatio = 4.0f)).isEqualTo(1.2f)
    }

    @Test
    fun decodesSmallCenteredDataMatrixSurroundedByClutter() {
        val payload = "\u001d010038627000123421400123456789\u001d2409876"
        val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.DATA_MATRIX, 0, 0)

        val width = 1920
        val height = 1080
        val rowStride = 1984 // padded stride > width, as CameraX YUV planes often use
        val frame = ByteArray(rowStride * height) { 0xF0.toByte() }

        // Dark clutter around the outer edges (simulating table/applicator edges and printed text)
        for (y in 0 until height) {
            for (x in 0 until 640) frame[y * rowStride + x] = 0x10.toByte()
            for (x in 1280 until width) frame[y * rowStride + x] = 0x10.toByte()
        }

        // Draw a small ~6px/module Data Matrix centered in the 1920x1080 frame
        drawCentered(frame, rowStride, width, height, matrix, modulePx = 6, inverted = false)

        val decoder = ApplicatorCodeDecoder()
        val decoded = decoder.decode(frame, rowStride, width, height)
        assertThat(decoded).isEqualTo(payload)
        assertThat(acceptApplicatorScan(decoded!!)).isTrue()
    }

    @Test
    fun decodesOffCenterQrCodeViaFullFrameFallback() {
        val payload = "\u001d010038627000123421400123456789\u001d2404321"
        val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, 220, 220)

        val width = 1280
        val height = 720
        val frame = ByteArray(width * height) { 0xF5.toByte() }
        // Place the QR code off to the left, outside the tight center crop
        drawAt(frame, width, matrix, originX = 40, originY = 250, modulePx = 1, inverted = false)

        val decoder = ApplicatorCodeDecoder()
        val decoded = decoder.decode(frame, width, width, height)
        assertThat(decoded).isEqualTo(payload)
    }

    @Test
    fun decodesInvertedDataMatrixOnAlternatingPass() {
        val payload = "\u001d010038627000123421400123456789\u001d2405555"
        val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.DATA_MATRIX, 0, 0)

        val width = 1280
        val height = 720
        val frame = ByteArray(width * height) { 0x10.toByte() }
        drawCentered(frame, width, width, height, matrix, modulePx = 6, inverted = true)

        val decoder = ApplicatorCodeDecoder()
        val decoded = decoder.decode(frame, width, width, height)
            ?: decoder.decode(frame, width, width, height)
        assertThat(decoded).isEqualTo(payload)
    }

    @Test
    fun handlesEmptyOrInvalidDimensionsSafely() {
        val decoder = ApplicatorCodeDecoder()
        assertThat(decoder.decode(ByteArray(0), 0, 0, 0)).isNull()
        assertThat(decoder.decode(ByteArray(100), 10, 20, 5)).isNull()
        assertThat(decoder.decode(ByteArray(100 * 100) { 0x80.toByte() }, 100, 100, 100)).isNull()
    }

    private fun drawCentered(
        frame: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
        matrix: BitMatrix,
        modulePx: Int,
        inverted: Boolean,
    ) {
        val codeW = matrix.width * modulePx
        val codeH = matrix.height * modulePx
        val originX = (width - codeW) / 2
        val originY = (height - codeH) / 2
        drawAt(frame, rowStride, matrix, originX, originY, modulePx, inverted)
    }

    private fun drawAt(
        frame: ByteArray,
        rowStride: Int,
        matrix: BitMatrix,
        originX: Int,
        originY: Int,
        modulePx: Int,
        inverted: Boolean,
    ) {
        val dark = if (inverted) 0xF0.toByte() else 0x10.toByte()
        val light = if (inverted) 0x10.toByte() else 0xF0.toByte()
        for (my in 0 until matrix.height) {
            for (mx in 0 until matrix.width) {
                val pixel = if (matrix.get(mx, my)) dark else light
                for (dy in 0 until modulePx) {
                    val y = originY + my * modulePx + dy
                    for (dx in 0 until modulePx) {
                        val x = originX + mx * modulePx + dx
                        frame[y * rowStride + x] = pixel
                    }
                }
            }
        }
    }
}
