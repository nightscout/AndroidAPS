package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** No animation on the desktop: the desktop app has no pump drivers, so it never shows this step. */
@Composable
internal actual fun EquilAnimationImage(animation: EquilAnimation, modifier: Modifier) = Unit
