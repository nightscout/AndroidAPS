package app.aaps.wear.tile.source

import android.content.Context
import android.content.res.Resources
import androidx.compose.ui.graphics.toArgb
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import app.aaps.wear.interaction.actions.SceneChangeActivity
import app.aaps.wear.interaction.actions.ScenePickerActivity
import app.aaps.wear.interaction.actions.ScenePurple
import app.aaps.wear.interaction.actions.sceneRuns
import app.aaps.wear.interaction.actions.storedActiveSceneState
import app.aaps.wear.interaction.actions.storedScenes
import app.aaps.wear.tile.Action
import app.aaps.wear.tile.TileSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class SceneSource(private val context: Context, private val sp: SP, private val aapsLogger: AAPSLogger) : TileSource {

    override fun getSelectedActions(): List<Action> {
        val sceneState = storedActiveSceneState(sp)
        sceneState?.takeIf { it.active }?.let { state ->
            aapsLogger.info(LTag.WEAR, "getSelectedActions: scene ${state.sceneName} is active, showing End" + if (state.chainTargetName != null) " and Skip" else "")
            // End, with the scene's name under it; and Skip when the phone says a follow-up can
            // start, with the follow-up's name under it - the two choices the phone's own End
            // dialog offers. A phone from before the follow-up fields sends neither name, and the
            // tile then looks as it did.
            // Both show "to the phone" after the tap, as the start of a scene does: the answer of the phone
            // takes a moment, and without the animation the tile showed again in that time.
            val message = context.resources.getString(R.string.action_scene_confirmation)
            return buildList {
                add(
                    Action(
                        buttonText = context.resources.getString(R.string.scene_end),
                        buttonTextSub = state.sceneName,
                        iconRes = R.drawable.ic_scene_end,
                        activityClass = BackgroundActionActivity::class.java.name,
                        action = EventData.ActionSceneStopPreCheck(),
                        message = message,
                    )
                )
                state.chainTargetName?.let { target ->
                    add(
                        Action(
                            buttonText = context.resources.getString(R.string.scene_skip),
                            buttonTextSub = target,
                            iconRes = R.drawable.ic_scene_skip,
                            activityClass = BackgroundActionActivity::class.java.name,
                            action = EventData.ActionSceneStopPreCheck(triggerChain = true),
                            message = message,
                        )
                    )
                }
                // Change, for a scene that still runs and a phone that sends its card. It opens the dialog with
                // the values of the scene.
                if (state.sceneRuns(System.currentTimeMillis())) {
                    add(
                        Action(
                            buttonText = context.resources.getString(R.string.scene_change),
                            iconRes = R.drawable.ic_scene_change,
                            activityClass = SceneChangeActivity::class.java.name,
                        )
                    )
                }
            }
        }
        val scenes = storedScenes(sp)
        val slotValues = (1..4).map { sp.getString(preferenceKey(it), SLOT_AUTO) }

        // Slots explicitly pinned to a scene id are resolved first and removed from the auto pool,
        // so an "Automatic" slot never duplicates a scene another slot already claims.
        val explicitIds = slotValues.filterNot { it in FIXED_SLOT_VALUES }.toSet()
        val autoPool = scenes.filterNot { it.id in explicitIds }.iterator()

        return slotValues.mapNotNull { value ->
            when (value) {
                SLOT_NONE    -> null
                SLOT_AUTO    -> if (autoPool.hasNext()) sceneAction(autoPool.next()) else null
                // The Ongoing scene starts from the card of the phone. A phone that sends none cannot start it,
                // and then the place is empty, as for a scene that is not in the list any more.
                SLOT_ONGOING -> if (sceneState?.card?.ongoing == true) ongoingAction() else null
                SLOT_PICKER  -> pickerAction()
                else         -> scenes.find { it.id == value }?.let { sceneAction(it) }
            }
        }
    }

    private fun sceneAction(entry: EventData.SceneList.SceneEntry): Action =
        Action(
            buttonText = entry.title,
            iconRes = R.drawable.ic_scene_purple,
            activityClass = BackgroundActionActivity::class.java.name,
            action = EventData.ActionScenePreCheck(entry.id, entry.title),
            message = context.resources.getString(R.string.action_scene_confirmation),
        ).also { aapsLogger.info(LTag.WEAR, """getSelectedActions: scene ${entry.title} id=${entry.id}""") }

    /** Opens the dialog that starts the Ongoing scene. Its icon is in the scene colour, as on the phone. */
    private fun ongoingAction(): Action =
        Action(
            buttonText = context.resources.getString(R.string.scene_ongoing),
            iconRes = R.drawable.ic_target_manual,
            activityClass = SceneChangeActivity::class.java.name,
            iconTint = ScenePurple.toArgb(),
        )

    /** Opens the picker with all scenes of the phone: the tile has only four places. */
    private fun pickerAction(): Action =
        Action(
            buttonText = context.resources.getString(R.string.menu_scenes),
            iconRes = R.drawable.ic_scene_purple,
            activityClass = ScenePickerActivity::class.java.name,
        )

    override fun getValidFor(): Long? = null

    /** Scene entries currently known to the watch, for the tile settings picker. */
    fun getSceneEntries(): List<EventData.SceneList.SceneEntry> = storedScenes(sp)

    private fun preferenceKey(index: Int) = "tile_scene_$index"

    override fun getResourceReferences(resources: Resources): List<Int> =
        listOf(R.drawable.ic_scene_purple, R.drawable.ic_scene_end, R.drawable.ic_scene_skip, R.drawable.ic_scene_change, R.drawable.ic_target_manual)

    companion object {

        /** Slot not deliberately touched by the user — auto-fills with the next unclaimed scene. */
        const val SLOT_AUTO = "auto"

        /** Slot deliberately emptied by the user in the settings screen — stays empty. */
        const val SLOT_NONE = "none"

        /** Slot with the Ongoing scene: it opens the dialog that starts it. The id of that scene on the phone is the same word. */
        const val SLOT_ONGOING = "ongoing"

        /** Slot with the button that opens the scene picker. */
        const val SLOT_PICKER = "picker"

        /** The slot values that are not the id of a scene of the phone's list. */
        private val FIXED_SLOT_VALUES = setOf(SLOT_AUTO, SLOT_NONE, SLOT_ONGOING, SLOT_PICKER)
    }
}
