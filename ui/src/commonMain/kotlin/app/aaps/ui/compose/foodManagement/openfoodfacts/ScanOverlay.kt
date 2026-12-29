package app.aaps.ui.compose.foodManagement.openfoodfacts

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import app.aaps.core.ui.compose.AapsSpacing

/**
 * Drawn over the camera while a barcode is looked for: the area outside a frame is darker, the
 * corners of the frame show where to put the barcode, and a line moves up and down in it. It shows
 * that the scan is running. The reader still reads the whole picture, not only the frame.
 */
@Composable
internal fun ScanOverlay(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "scan")
    // 0 = top of the frame, 1 = bottom: the line goes down, then up again.
    val position by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = SWEEP_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "scanLine"
    )
    Canvas(
        // Offscreen, so that the frame can be cut out of the dark area.
        modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    ) {
        // A product barcode is wider than high: the frame is too.
        val frameSize = Size(size.width * FRAME_WIDTH, size.height * FRAME_HEIGHT)
        val frame = Rect(Offset((size.width - frameSize.width) / 2, (size.height - frameSize.height) / 2), frameSize)

        drawRect(Color.Black.copy(alpha = DIM_ALPHA))
        drawRect(Color.Transparent, topLeft = frame.topLeft, size = frame.size, blendMode = BlendMode.Clear)

        val corner = AapsSpacing.scanFrameCornerLength.toPx()
        val stroke = AapsSpacing.scanFrameStroke.toPx()
        listOf(
            frame.topLeft to Offset(1f, 1f),
            frame.topRight to Offset(-1f, 1f),
            frame.bottomLeft to Offset(1f, -1f),
            frame.bottomRight to Offset(-1f, -1f),
        ).forEach { (point, direction) ->
            drawLine(color, point, point + Offset(corner * direction.x, 0f), stroke, StrokeCap.Round)
            drawLine(color, point, point + Offset(0f, corner * direction.y), stroke, StrokeCap.Round)
        }

        // The line fades at both ends, so that it looks like a light and not like a part of the frame.
        val y = frame.top + frame.height * position
        drawLine(
            brush = Brush.horizontalGradient(listOf(Color.Transparent, color, Color.Transparent), startX = frame.left, endX = frame.right),
            start = Offset(frame.left, y),
            end = Offset(frame.right, y),
            strokeWidth = AapsSpacing.scanLineStroke.toPx()
        )
    }
}

private const val SWEEP_MILLIS = 1600
private const val FRAME_WIDTH = 0.8f
private const val FRAME_HEIGHT = 0.5f
private const val DIM_ALPHA = 0.45f
