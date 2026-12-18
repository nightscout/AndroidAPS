package app.aaps.core.ui.compose.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Icon for Sibionics Native CGM Plugin.
 *
 * The GS1 sensor standing upright: adhesive patch under a long oval body
 * with the round logo, so it stays recognisable at icon size.
 * Bounding box: (viewport: 24x24, ~82% height)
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
            moveTo(12f, 2.2f)
            arcToRelative(5.7f, 5.7f, 0f, false, true, 5.7f, 5.7f)
            lineTo(17.7f, 16.1f)
            arcToRelative(5.7f, 5.7f, 0f, false, true, -11.4f, 0f)
            lineTo(6.3f, 7.9f)
            arcToRelative(5.7f, 5.7f, 0f, false, true, 5.7f, -5.7f)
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
            moveTo(12f, 3.2f)
            arcToRelative(4.6f, 4.6f, 0f, false, true, 4.6f, 4.6f)
            lineTo(16.6f, 16.2f)
            arcToRelative(4.6f, 4.6f, 0f, false, true, -9.2f, 0f)
            lineTo(7.4f, 7.8f)
            arcToRelative(4.6f, 4.6f, 0f, false, true, 4.6f, -4.6f)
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
            moveTo(10f, 12f)
            arcToRelative(2f, 2f, 0f, true, true, 4f, 0f)
            arcToRelative(2f, 2f, 0f, true, true, -4f, 0f)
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
    }.build()
}
