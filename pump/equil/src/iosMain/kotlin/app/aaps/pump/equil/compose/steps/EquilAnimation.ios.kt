package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * No animation on iOS yet: the step shows its text only. iOS does not include `EquilRegistration` yet, so no user sees
 * this step here. How to show the GIF files on iOS is decided with the iOS registration.
 */
@Composable
internal actual fun EquilAnimationImage(animation: EquilAnimation, modifier: Modifier) = Unit
