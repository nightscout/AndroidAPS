package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The animations of the wizard steps: how to put the pump together, attach it to the base and take it off. */
internal enum class EquilAnimation { ASSEMBLE, ATTACH, DETACH }

/**
 * Shows [animation]. The animations are GIF files, which Compose Multiplatform cannot play, so each platform shows them
 * its own way. The step text above says what to do, also without the picture.
 */
@Composable
internal expect fun EquilAnimationImage(animation: EquilAnimation, modifier: Modifier)
