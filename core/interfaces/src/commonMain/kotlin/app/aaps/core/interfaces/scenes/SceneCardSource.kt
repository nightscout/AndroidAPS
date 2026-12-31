package app.aaps.core.interfaces.scenes

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.GlucoseUnit

/**
 * The card at the top of the scenes sheet: the running scene with its values, or with none running the Ongoing scene,
 * which starts from what the phone has now ([ongoing]).
 */
@Immutable
data class SceneCardState(
    val ongoing: Boolean,
    val name: String,
    val iconKey: String,
    val base: SceneValues,
    val units: GlucoseUnit,
    /** Where the target starts when the scene sets none: the target of the profile */
    val startTargetMgdl: Double,
    /** Localized reason why nothing can be applied now, or null when it can */
    val disabledReason: String? = null
)

/**
 * Reads the scene card as it is now. The scenes sheet of the phone and the scene screens of the watch both take it
 * from here, so a change starts from the same values on both.
 */
interface SceneCardSource {

    /**
     * The running scene's values, or with no scene running what the phone has now. A value the scene does not set shows
     * what applies now: the profile percentage, the SMB in force. Its target shows none, and a step sets one from the
     * target of the profile.
     *
     * [SceneCardState.disabledReason] is set only for what this device knows itself: the Ongoing scene cannot start
     * while the pump is disconnected or not set up. A client adds its own reason when its master is not reachable.
     *
     * @return null when no profile is set
     */
    suspend fun card(): SceneCardState?
}
