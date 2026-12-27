package app.aaps.plugins.source.libre2.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A round sensor seen from above: the rim, the disc and the small hole in the middle. Drawn for AAPS, not a logo. */
val IcPluginLibre2: ImageVector by lazy {
    ImageVector.Builder(
        name = "IcPluginLibre2",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
            // Rim: r = 10.8 outside, 9.6 inside
            moveTo(1.2f, 12f)
            arcToRelative(10.8f, 10.8f, 0f, true, true, 21.6f, 0f)
            arcToRelative(10.8f, 10.8f, 0f, true, true, -21.6f, 0f)
            close()
            moveTo(2.4f, 12f)
            arcToRelative(9.6f, 9.6f, 0f, true, true, 19.2f, 0f)
            arcToRelative(9.6f, 9.6f, 0f, true, true, -19.2f, 0f)
            close()
            // Disc: r = 8.2, with a hole of r = 1.2
            moveTo(3.8f, 12f)
            arcToRelative(8.2f, 8.2f, 0f, true, true, 16.4f, 0f)
            arcToRelative(8.2f, 8.2f, 0f, true, true, -16.4f, 0f)
            close()
            moveTo(10.8f, 12f)
            arcToRelative(1.2f, 1.2f, 0f, true, true, 2.4f, 0f)
            arcToRelative(1.2f, 1.2f, 0f, true, true, -2.4f, 0f)
            close()
        }
    }.build()
}
