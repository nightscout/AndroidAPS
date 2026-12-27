package app.aaps.ui.compose.foodManagement

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result as ZXingResult
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal actual fun FoodBarcodeScanner(
    modifier: Modifier,
    onEvent: (FoodBarcodeScanEvent) -> Unit,
) {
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
        CameraPreview(onEvent = onEvent, modifier = modifier)
    } else if (refused) {
        Box(modifier = modifier.padding(AapsSpacing.large), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
            ) {
                Text(
                    text = stringResource(UiStrings.barcode_camera_permission_denied),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                    Text(stringResource(UiStrings.barcode_camera_retry))
                }
            }
        }
    }
}

@Composable
private fun CameraPreview(onEvent: (FoodBarcodeScanEvent) -> Unit, modifier: Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnEvent by rememberUpdatedState(onEvent)
    val analysisExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val isActive = remember { AtomicBoolean(true) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val lineColor = MaterialTheme.colorScheme.primary
    val infiniteTransition = rememberInfiniteTransition(label = "Barcode scan line")
    val scanLinePosition by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "Barcode scan line position"
    )
    DisposableEffect(Unit) {
        onDispose {
            isActive.set(false)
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
                val providerFuture = ProcessCameraProvider.getInstance(viewContext)
                providerFuture.addListener({
                    if (!isActive.get()) return@addListener
                    try {
                        val provider = providerFuture.get()
                        if (!isActive.get()) return@addListener
                        cameraProvider = provider
                        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                        val analysis = ImageAnalysis.Builder()
                            .setResolutionSelector(
                                ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            Size(1920, 1080),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                            )
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(
                                    analysisExecutor,
                                    BarcodeAnalyzer { code ->
                                        if (isActive.get()) {
                                            mainExecutor.execute {
                                                if (isActive.get()) currentOnEvent(FoodBarcodeScanEvent.Scanned(code))
                                            }
                                        }
                                    }
                                )
                            }
                        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                        if (!isActive.get()) provider.unbind(preview, analysis)
                    } catch (error: Exception) {
                        if (isActive.get()) mainExecutor.execute { currentOnEvent(FoodBarcodeScanEvent.Failed(error)) }
                    }
                }, mainExecutor)
                previewView
            }
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val verticalPadding = 24.dp.toPx()
            val lineX = size.width * scanLinePosition
            drawLine(
                color = lineColor,
                start = Offset(lineX, verticalPadding),
                end = Offset(lineX, size.height - verticalPadding),
                strokeWidth = 3.dp.toPx()
            )
        }
    }
}

/** Reads common retail product barcodes from each camera frame. Runs on the analysis thread. */
private class BarcodeAnalyzer(private val onDecoded: (String) -> Unit) : ImageAnalysis.Analyzer {

    private val decoder = FoodBarcodeDecoder()
    private val stabilizer = BarcodeScanStabilizer()
    private val hasDecoded = AtomicBoolean(false)

    override fun analyze(image: ImageProxy) {
        try {
            if (hasDecoded.get()) return
            val plane = image.planes.firstOrNull() ?: return
            val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
            val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
            stabilizer.accept(decoder.decode(source))?.let { code ->
                if (hasDecoded.compareAndSet(false, true)) onDecoded(code)
            }
        } catch (_: Exception) {
            // A frame that cannot be read is skipped. The analyzer tries the next frame.
        } finally {
            image.close()
        }
    }
}

internal class FoodBarcodeDecoder {

    private val reader = MultiFormatReader()

    fun decode(source: LuminanceSource): String? {
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val result = decode(bitmap, EAN_13_HINTS) ?: decode(bitmap, BARCODE_HINTS) ?: return null
        return result.text.takeIf(String::isNotBlank)?.let {
            if (result.barcodeFormat == BarcodeFormat.UPC_A) "0$it" else it
        }
    }

    private fun decode(bitmap: BinaryBitmap, hints: Map<DecodeHintType, Any>): ZXingResult? =
        try {
            reader.decode(bitmap, hints)
        } catch (_: NotFoundException) {
            null
        } finally {
            reader.reset()
        }

    private companion object {

        val EAN_13_HINTS = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13)
        )

        val BARCODE_HINTS = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A,
                BarcodeFormat.UPC_E,
                BarcodeFormat.ITF,
                BarcodeFormat.CODE_128,
                BarcodeFormat.RSS_14,
                BarcodeFormat.RSS_EXPANDED
            )
        )
    }
}

internal class BarcodeScanStabilizer {

    private var lastBarcode: String? = null
    private var matchingFrames = 0

    fun accept(barcode: String?): String? {
        if (barcode == null) {
            lastBarcode = null
            matchingFrames = 0
            return null
        }
        if (barcode == lastBarcode) matchingFrames++ else {
            lastBarcode = barcode
            matchingFrames = 1
        }
        return barcode.takeIf { matchingFrames >= REQUIRED_MATCHING_FRAMES }
    }

    private companion object {

        const val REQUIRED_MATCHING_FRAMES = 3
    }
}
