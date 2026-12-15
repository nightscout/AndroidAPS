package app.aaps.core.ui.compose.pump

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import app.aaps.core.ui.compose.AapsSpacing

/**
 * The picture of the pump at the top of its overview screen, given as `customContent` of [PumpOverviewScreen].
 *
 * Every pump shows its picture at the same height, [AapsSpacing.pumpPictureHeight], scaled to fit. A picture that
 * only fills the width grows with the screen: the Diaconn G8 picture was about 1.7 times too tall that way.
 */
@Composable
fun PumpPicture(painter: Painter, modifier: Modifier = Modifier) {
    Image(
        painter = painter,
        contentDescription = null,
        modifier = modifier
            .fillMaxWidth()
            .height(AapsSpacing.pumpPictureHeight),
        contentScale = ContentScale.Fit
    )
}

/** [PumpPicture] for a picture drawn in code. */
@Composable
fun PumpPicture(imageVector: ImageVector, modifier: Modifier = Modifier) {
    PumpPicture(rememberVectorPainter(imageVector), modifier)
}
