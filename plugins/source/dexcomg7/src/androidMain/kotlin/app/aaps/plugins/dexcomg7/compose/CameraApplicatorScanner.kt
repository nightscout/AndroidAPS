package app.aaps.plugins.dexcomg7.compose

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.util.Size
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

internal actual fun g7ApplicatorScanner(): G7ApplicatorScanner? = CameraApplicatorScanner

/**
 * The applicator scanner on Android: a CameraX preview, each frame read by ZXing.
 *
 * Built the same way as the client set-up QR scanner of `:plugins:sync`, which already runs
 * without Google Play services. The camera permission is asked here, the first time the scan
 * opens, and not in the setup wizard: only a person who scans needs it.
 *
 * The idea follows `G7BarcodeScanner` in nightscout/AndroidAPS pull request 5397 (Dexcom G7 direct,
 * by t1dude, commit `bec1b16ba20`), written again on this driver. See the NOTICE file of
 * `:plugins:source:dexcomg7:driver`.
 */
object CameraApplicatorScanner : G7ApplicatorScanner {

    @Composable
    override fun CameraView(onScanned: (String) -> Boolean, modifier: Modifier) {
        val context = LocalContext.current
        var granted by remember {
            mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        var refused by remember { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            granted = allowed
            refused = !allowed
        }
        LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

        if (granted) {
            CameraPreview(onScanned = onScanned, modifier = modifier)
        } else {
            Box(modifier = modifier.padding(AapsSpacing.xxLarge), contentAlignment = Alignment.Center) {
                if (refused) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(AapsSpacing.large),
                    ) {
                        Text(
                            text = stringResource(DexcomG7Strings.dexcom_g7_applicator_scan_camera_refused),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                            Text(stringResource(DexcomG7Strings.dexcom_g7_applicator_scan_retry))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Minimum zoom allowed via pinch: keep at 1x (or the device's supported floor if higher) so phones
 * with a fixed-focus ultrawide below 1x stay on the main autofocus lens.
 */
internal fun minPinchZoom(minZoomRatio: Float, maxZoomRatio: Float): Float =
    1f.coerceIn(minZoomRatio, maxZoomRatio)

/**
 * Default opening zoom: 2x lets the user hold the phone at a comfortable focus distance while
 * making the small ~9 mm applicator Data Matrix large enough in pixels for ZXing.
 */
internal fun defaultZoomRatio(minZoomRatio: Float, maxZoomRatio: Float): Float =
    2f.coerceIn(minPinchZoom(minZoomRatio, maxZoomRatio), maxZoomRatio)

private const val VIEWFINDER_FRACTION = 0.55f

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CameraPreview(onScanned: (String) -> Boolean, modifier: Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnScanned by rememberUpdatedState(onScanned)
    val analysisExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    // Set once a code was taken, so the frames still in flight do not deliver it a second time.
    val done = remember { AtomicBoolean(false) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var currentZoom by remember { mutableStateOf(1f) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(800)
            focusTapOffset = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            boundCamera?.cameraControl?.enableTorch(false)
            cameraProvider?.unbindAll()
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                val previewView = PreviewView(viewContext).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                val mainExecutor = ContextCompat.getMainExecutor(viewContext)

                val scaleDetector = ScaleGestureDetector(
                    viewContext,
                    object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val camera = boundCamera ?: return false
                            val zoomState = camera.cameraInfo.zoomState.value ?: return false
                            val minZoom = minPinchZoom(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                            val target = (currentZoom * detector.scaleFactor).coerceIn(minZoom, zoomState.maxZoomRatio)
                            currentZoom = target
                            camera.cameraControl.setZoomRatio(target)
                            return true
                        }
                    },
                )

                val tapDetector = GestureDetector(
                    viewContext,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDown(e: MotionEvent): Boolean = true

                        override fun onSingleTapUp(e: MotionEvent): Boolean {
                            if (scaleDetector.isInProgress) return false
                            val camera = boundCamera ?: return false
                            focusAt(camera, previewView, e.x, e.y)
                            focusTapOffset = Offset(e.x, e.y)
                            return true
                        }
                    },
                )

                previewView.setOnTouchListener { _, event ->
                    val scaled = scaleDetector.onTouchEvent(event)
                    val tapped = tapDetector.onTouchEvent(event)
                    scaled || tapped
                }

                val providerFuture = ProcessCameraProvider.getInstance(viewContext)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                                )
                                .build()
                        )
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { analysis ->
                            analysis.setAnalyzer(analysisExecutor, ApplicatorCodeAnalyzer { text ->
                                mainExecutor.execute {
                                    if (!done.get() && currentOnScanned(text)) done.set(true)
                                }
                            })
                        }
                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    boundCamera = camera
                    hasFlash = camera.cameraInfo.hasFlashUnit()

                    camera.cameraInfo.zoomState.value?.let { zoomState ->
                        val initial = defaultZoomRatio(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                        currentZoom = initial
                        camera.cameraControl.setZoomRatio(initial)
                    }

                    previewView.post {
                        if (previewView.width > 0 && previewView.height > 0) {
                            focusAt(camera, previewView, previewView.width / 2f, previewView.height / 2f)
                        }
                    }
                }, mainExecutor)
                previewView
            },
        )

        ScannerViewfinderOverlay(
            focusTapOffset = focusTapOffset,
            modifier = Modifier.fillMaxSize(),
        )

        if (hasFlash) {
            FilledTonalIconButton(
                onClick = {
                    val next = !torchOn
                    boundCamera?.cameraControl?.enableTorch(next)
                    torchOn = next
                },
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.55f),
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(AapsSpacing.medium),
            ) {
                Icon(
                    imageVector = if (torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                    contentDescription = stringResource(
                        if (torchOn) DexcomG7Strings.dexcom_g7_applicator_scan_torch_off
                        else DexcomG7Strings.dexcom_g7_applicator_scan_torch_on
                    ),
                )
            }
        }
    }
}

private fun focusAt(camera: Camera, previewView: PreviewView, x: Float, y: Float) {
    val point = previewView.meteringPointFactory.createPoint(x, y)
    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
        .setAutoCancelDuration(3, TimeUnit.SECONDS)
        .build()
    camera.cameraControl.startFocusAndMetering(action)
}

@Composable
private fun ScannerViewfinderOverlay(focusTapOffset: Offset?, modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val boxSide = minOf(size.width, size.height) * VIEWFINDER_FRACTION
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f
        val right = left + boxSide
        val bottom = top + boxSide
        val cornerRadius = 4.dp.toPx()

        // Dim outside the centered reticle so the user aims the Data Matrix into the center crop.
        drawRect(color = Color.Black.copy(alpha = 0.45f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = ComposeSize(boxSide, boxSide),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            blendMode = BlendMode.Clear,
        )

        val strokeWidth = 3.dp.toPx()
        val bracketLength = 24.dp.toPx()
        val bracketColor = Color.White

        // Top-left bracket
        drawLine(bracketColor, Offset(left, top + bracketLength), Offset(left, top), strokeWidth, StrokeCap.Round)
        drawLine(bracketColor, Offset(left, top), Offset(left + bracketLength, top), strokeWidth, StrokeCap.Round)
        // Top-right bracket
        drawLine(bracketColor, Offset(right - bracketLength, top), Offset(right, top), strokeWidth, StrokeCap.Round)
        drawLine(bracketColor, Offset(right, top), Offset(right, top + bracketLength), strokeWidth, StrokeCap.Round)
        // Bottom-left bracket
        drawLine(bracketColor, Offset(left, bottom - bracketLength), Offset(left, bottom), strokeWidth, StrokeCap.Round)
        drawLine(bracketColor, Offset(left, bottom), Offset(left + bracketLength, bottom), strokeWidth, StrokeCap.Round)
        // Bottom-right bracket
        drawLine(bracketColor, Offset(right - bracketLength, bottom), Offset(right, bottom), strokeWidth, StrokeCap.Round)
        drawLine(bracketColor, Offset(right, bottom), Offset(right, bottom - bracketLength), strokeWidth, StrokeCap.Round)

        focusTapOffset?.let { tap ->
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = 28.dp.toPx(),
                center = tap,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

/**
 * Looks for the applicator code in the brightness plane of each camera frame. Runs on the
 * analysis thread.
 *
 * The applicator carries a GS1 Data Matrix. QR is read as well, so a code that was printed again
 * as a QR code still works; the start wizard checks the text with the parser either way.
 */
private class ApplicatorCodeAnalyzer(private val onDecoded: (String) -> Unit) : ImageAnalysis.Analyzer {

    private val decoder = ApplicatorCodeDecoder()
    private var yBuffer = ByteArray(0)

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer.duplicate().apply { rewind() }
            // The last row is often shorter than the stride, so the block is padded to full rows.
            val needed = plane.rowStride * image.height
            if (yBuffer.size < needed) yBuffer = ByteArray(needed)
            buffer.get(yBuffer, 0, minOf(buffer.remaining(), needed))
            val text = decoder.decode(yBuffer, plane.rowStride, image.width, image.height)
            if (!text.isNullOrEmpty()) onDecoded(text)
        } catch (_: Exception) {
            // A frame that cannot be read (a damaged code, a checksum error): the next frame is tried.
        } finally {
            image.close()
        }
    }
}

/**
 * Multi-pass ZXing decoder for the applicator luminance plane.
 *
 * ZXing's `DataMatrixReader` starts `WhiteRectangleDetector` at the exact image center and fails
 * when surrounding label text or edges merge into the search box. Cropping to centered squares
 * matching the on-screen reticle isolates the Data Matrix, and trying both `HybridBinarizer` and
 * `GlobalHistogramBinarizer` handles small high-contrast labels under uneven lighting.
 */
internal class ApplicatorCodeDecoder {

    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.DATA_MATRIX, BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            )
        )
    }

    private var frameCount = 0

    fun decode(bytes: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width) return null
        if (bytes.size < rowStride * height) return null
        val frame = frameCount++
        val shortSide = minOf(width, height)

        // 1. Tight center square (~50% of short side) matching the viewfinder reticle.
        val tight = centerSquare(bytes, rowStride, width, height, (shortSide * 0.50f).toInt())
        decodeWith(tight, useGlobalHistogram = false)?.let { return it }
        decodeWith(tight, useGlobalHistogram = true)?.let { return it }

        // 2. Medium center square (~75% of short side) for closer or slightly off-center codes.
        val medium = centerSquare(bytes, rowStride, width, height, (shortSide * 0.75f).toInt())
        decodeWith(medium, useGlobalHistogram = false)?.let { return it }

        // 3. Alternating fallback passes to stay well within the per-frame budget:
        //    even frames -> full frame (larger / off-center QR or Data Matrix)
        //    odd frames  -> inverted tight crop (glare / light-on-dark codes)
        if (frame % 2 == 0) {
            val full = PlanarYUVLuminanceSource(bytes, rowStride, height, 0, 0, width, height, false)
            decodeWith(full, useGlobalHistogram = false)?.let { return it }
        } else {
            decodeWith(tight.invert(), useGlobalHistogram = false)?.let { return it }
        }
        return null
    }

    private fun centerSquare(
        bytes: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
        targetSide: Int,
    ): PlanarYUVLuminanceSource {
        val side = targetSide.coerceIn(1, minOf(width, height))
        val left = (width - side) / 2
        val top = (height - side) / 2
        return PlanarYUVLuminanceSource(bytes, rowStride, height, left, top, side, side, false)
    }

    private fun decodeWith(source: LuminanceSource, useGlobalHistogram: Boolean): String? {
        val binarizer = if (useGlobalHistogram) GlobalHistogramBinarizer(source) else HybridBinarizer(source)
        return try {
            reader.decodeWithState(BinaryBitmap(binarizer)).text?.takeIf { it.isNotEmpty() }
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
