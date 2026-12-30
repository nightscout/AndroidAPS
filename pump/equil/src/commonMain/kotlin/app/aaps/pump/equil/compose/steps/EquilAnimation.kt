package app.aaps.pump.equil.compose.steps

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.aaps.pump.equil.resources.Res
import app.aaps.pump.equil.resources.equil_assemble_00
import app.aaps.pump.equil.resources.equil_assemble_01
import app.aaps.pump.equil.resources.equil_assemble_02
import app.aaps.pump.equil.resources.equil_assemble_03
import app.aaps.pump.equil.resources.equil_assemble_04
import app.aaps.pump.equil.resources.equil_attach_00
import app.aaps.pump.equil.resources.equil_attach_01
import app.aaps.pump.equil.resources.equil_attach_02
import app.aaps.pump.equil.resources.equil_attach_03
import app.aaps.pump.equil.resources.equil_attach_04
import app.aaps.pump.equil.resources.equil_attach_05
import app.aaps.pump.equil.resources.equil_detach_00
import app.aaps.pump.equil.resources.equil_detach_01
import app.aaps.pump.equil.resources.equil_detach_02
import app.aaps.pump.equil.resources.equil_detach_03
import app.aaps.pump.equil.resources.equil_detach_04
import app.aaps.pump.equil.resources.equil_detach_05
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.compose.resources.rememberResourceEnvironment
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The animations of the wizard steps: how to put the pump together, attach it to the base and take it off.
 *
 * Each animation was a GIF file. Compose Multiplatform cannot play a GIF, so each frame is a PNG file, made full-size
 * from the GIF (offsets and disposal applied), in the order of the GIF.
 */
internal enum class EquilAnimation(val frames: List<DrawableResource>) {

    ASSEMBLE(
        listOf(
            Res.drawable.equil_assemble_00, Res.drawable.equil_assemble_01, Res.drawable.equil_assemble_02,
            Res.drawable.equil_assemble_03, Res.drawable.equil_assemble_04
        )
    ),
    ATTACH(
        listOf(
            Res.drawable.equil_attach_00, Res.drawable.equil_attach_01, Res.drawable.equil_attach_02,
            Res.drawable.equil_attach_03, Res.drawable.equil_attach_04, Res.drawable.equil_attach_05
        )
    ),
    DETACH(
        listOf(
            Res.drawable.equil_detach_00, Res.drawable.equil_detach_01, Res.drawable.equil_detach_02,
            Res.drawable.equil_detach_03, Res.drawable.equil_detach_04, Res.drawable.equil_detach_05
        )
    )
}

/** How long each frame shows. Every frame of the GIF files had a delay of 1 s. */
private val FRAME_TIME = 1.seconds

/**
 * Plays [animation] in a loop, as the GIF files did.
 *
 * The frames are not read with `painterResource`: its cache keeps each decoded image until the app ends, about 5 MB per
 * frame. Here only the frame on the screen and the next one are in memory, and only while the step shows. The next
 * frame is decoded while the current one shows. Nothing shows until the first frame is decoded.
 */
@Composable
internal fun EquilAnimationImage(animation: EquilAnimation, modifier: Modifier) {
    val environment = rememberResourceEnvironment()
    var frame by remember(animation) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(animation, environment) {
        var index = 0
        var next = decodeFrame(environment, animation.frames[index])
        while (true) {
            frame = next
            val shown = TimeSource.Monotonic.markNow()
            index = (index + 1) % animation.frames.size
            next = decodeFrame(environment, animation.frames[index])
            delay(FRAME_TIME - shown.elapsedNow())
        }
    }
    frame?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            modifier = modifier,
            alignment = Alignment.Center,
            contentScale = ContentScale.Fit
        )
    }
}

private suspend fun decodeFrame(environment: ResourceEnvironment, resource: DrawableResource): ImageBitmap =
    withContext(Dispatchers.Default) { getDrawableResourceBytes(environment, resource).decodeToImageBitmap() }
