package app.aaps.pump.omnipod.common.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.aaps.pump.omnipod.common.resources.Res
import app.aaps.pump.omnipod.common.resources.ic_pod
import org.jetbrains.compose.resources.painterResource

@Composable
fun PodImage(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(Res.drawable.ic_pod),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .graphicsLayer {
                rotationX = 180f
                rotationY = 180f
            }
    )
}
