package app.aaps.core.ui.compose.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Icon for Sibionics Native CGM Plugin.
 *
 * The GS1 sensor: adhesive patch under an oval body with the round logo.
 * Bounding box: (viewport: 24x24, ~85% width)
 *
 * @see IcPluginSibionicsPreview
 */
val IcPluginSibionics: ImageVector by lazy {
    ImageVector.Builder(
        name = "IcPluginSibionics",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        group(rotate = -20f, pivotX = 12f, pivotY = 12f) {
            // Adhesive patch
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = 0.15f,
                stroke = null,
                strokeAlpha = 1.0f,
                strokeLineWidth = 1.0f,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Miter,
                strokeLineMiter = 1.0f
            ) {
                moveTo(8.8f, 6.2f)
                lineTo(15.2f, 6.2f)
                arcToRelative(5.8f, 5.8f, 0f, false, true, 0f, 11.6f)
                lineTo(8.8f, 17.8f)
                arcToRelative(5.8f, 5.8f, 0f, false, true, 0f, -11.6f)
                close()
            }
            // Sensor body
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = 0.22f,
                stroke = SolidColor(Color.Black),
                strokeAlpha = 1.0f,
                strokeLineWidth = 1.4f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.2f, 7.2f)
                lineTo(14.8f, 7.2f)
                arcToRelative(4.8f, 4.8f, 0f, false, true, 0f, 9.6f)
                lineTo(9.2f, 16.8f)
                arcToRelative(4.8f, 4.8f, 0f, false, true, 0f, -9.6f)
                close()
            }
            // Logo ring
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeAlpha = 0.9f,
                strokeLineWidth = 1.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10.1f, 12f)
                arcToRelative(1.9f, 1.9f, 0f, true, true, 3.8f, 0f)
                arcToRelative(1.9f, 1.9f, 0f, true, true, -3.8f, 0f)
                close()
            }
            // Logo center
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = 1.0f,
                stroke = null,
                strokeAlpha = 1.0f,
                strokeLineWidth = 1.0f,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Miter,
                strokeLineMiter = 1.0f
            ) {
                moveTo(11.45f, 12f)
                arcToRelative(0.55f, 0.55f, 0f, true, true, 1.1f, 0f)
                arcToRelative(0.55f, 0.55f, 0f, true, true, -1.1f, 0f)
                close()
            }
        }
    }.build()
}
