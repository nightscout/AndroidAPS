package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import app.aaps.pump.equil.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage

/** Glide plays the GIF files from the Android resources. */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal actual fun EquilAnimationImage(animation: EquilAnimation, modifier: Modifier) {
    GlideImage(
        model = when (animation) {
            EquilAnimation.ASSEMBLE -> R.drawable.equil_animation_wizard_assemble
            EquilAnimation.ATTACH   -> R.drawable.equil_animation_wizard_attach
            EquilAnimation.DETACH   -> R.drawable.equil_animation_wizard_detach
        },
        contentDescription = null,
        modifier = modifier,
        alignment = Alignment.Center,
        contentScale = ContentScale.Fit
    )
}
