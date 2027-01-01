package app.aaps.wear.interaction.actions

import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.SceneList.SceneEntry
import app.aaps.wear.R
import app.aaps.wear.comm.DataLayerListenerServiceWear
import app.aaps.wear.interaction.utils.MenuListActivity
import kotlinx.coroutines.CoroutineStart

/** One row of the scene picker. */
internal sealed interface SceneChoice {

    /** Different for each row of one list. The menu finds the tapped row by it. */
    val key: String

    /** Opens the dialog that changes the running scene. */
    data object Change : SceneChoice {

        override val key = "change"
    }

    /** Ends the active scene. */
    data object End : SceneChoice {

        override val key = "end"
    }

    /** Ends the active scene and starts its follow-up scene [target]. */
    data class Skip(val target: String) : SceneChoice {

        override val key = "skip"
    }

    /** Opens the dialog that starts the Ongoing scene. */
    data object Ongoing : SceneChoice {

        override val key = "ongoing"
    }

    /** Starts a scene of the list the phone sent. */
    data class Start(val entry: SceneEntry) : SceneChoice {

        override val key = "scene:${entry.id}"
    }
}

/**
 * The rows of the picker, from the top. While a scene runs: Change, End and, when the scene has a follow-up that can
 * start, Skip. With no scene running: Ongoing. Then the scenes in the order of the phone. They are there while a
 * scene runs too, as on the phone: the phone then ends the running scene first and says so in its confirmation.
 *
 * A scene that ended and whose banner is still open on the phone can only be ended, so it has End but no Change.
 * A phone that sends no card cannot change a scene from the watch. Then there is no Change and no Ongoing.
 *
 * @param state the active-scene state the phone sent, or null when the watch has none
 * @param scenes the scenes the phone sent
 */
internal fun sceneChoices(state: EventData.ActiveSceneState?, scenes: List<SceneEntry>, now: Long): List<SceneChoice> = buildList {
    val runs = state?.sceneRuns(now) == true
    if (runs) add(SceneChoice.Change)
    if (state?.active == true) {
        add(SceneChoice.End)
        state.chainTargetName?.let { add(SceneChoice.Skip(it)) }
    }
    if (!runs && state?.card?.ongoing == true) add(SceneChoice.Ongoing)
    scenes.forEach { add(SceneChoice.Start(it)) }
}

/**
 * The group of a row. The picker has three, in this order: what the wearer does with the active scene (Change, End,
 * Skip), the Ongoing scene, and the scenes that the user made on the phone.
 */
private val SceneChoice.group: Int
    get() = when (this) {
        SceneChoice.Change,
        SceneChoice.End,
        is SceneChoice.Skip  -> 0

        SceneChoice.Ongoing  -> 1
        is SceneChoice.Start -> 2
    }

/**
 * The places of the rows that get a line above them: the first row of each group that has another group above it.
 * It is empty when the list has only one group, so there is nothing to divide.
 */
internal fun dividerRows(choices: List<SceneChoice>): Set<Int> =
    choices.indices.filter { it > 0 && choices[it].group != choices[it - 1].group }.toSet()

/** What the watch sends to the phone for this row, or null for a row that opens the dialog. */
internal fun SceneChoice.toCommand(): EventData? = when (this) {
    SceneChoice.End      -> EventData.ActionSceneStopPreCheck()
    is SceneChoice.Skip  -> EventData.ActionSceneStopPreCheck(triggerChain = true)
    is SceneChoice.Start -> EventData.ActionScenePreCheck(entry.id, entry.title)

    SceneChoice.Change,
    SceneChoice.Ongoing  -> null
}

/**
 * Picker with what the wearer can do with scenes: change or end the running scene, start the Ongoing scene, or start
 * a scene of the phone. "Scenes" in the main menu opens it, and so does the "Scenes" button of the scene tile.
 *
 * It also opens when the wearer asks for a temp target or a profile switch while a scene runs. The running scene
 * owns them, so they are changed here (see `isOwnedByRunningScene`). The phone opens its scenes sheet the same way.
 *
 * The header shows the active scene and the time it has left. A thin line divides the rows for the active scene,
 * the Ongoing scene and the scenes that the user made (see [dividerRows]). A row sends its command through
 * [BackgroundActionActivity], as the scene tile does. The phone asks the wearer to confirm on the watch, so the
 * picker has no confirm step.
 *
 * On open it shows what the watch has stored. It also asks the phone for the scenes and the state, and shows them
 * when the answer comes.
 *
 * After a choice the picker stays when the menu opened it, so the wearer sees what the choice did. It closes when
 * a tile button opened it or when it came in place of a temp target or a profile switch (see `finishAfterChoice`).
 */
class ScenePickerActivity : MenuListActivity() {

    private var scenes: List<SceneEntry>? = null
    private var state: EventData.ActiveSceneState? = null

    /** False until [state] was read from the store. Null in [state] is also a value: the watch has no state. */
    private var stateRead = false
    private var choices: List<SceneChoice> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.menu_scenes)
        super.onCreate(savedInstanceState)
        // A tap on the time of the Overview watchface opens this picker directly
        if (closedWhileWearControlIsOff()) return
        // Built from the events directly: reading SP here could race with the SP write of DataHandlerWear for
        // the same event. lifecycleScope is Main and ends with the activity.
        rxBus.toFlow(EventData.SceneList::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                scenes = it.entries
                refreshElements()
            }
        rxBus.toFlow(EventData.ActiveSceneState::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                state = it
                stateRead = true
                refreshElements()
                showHeader()
            }
        rxBus.send(EventWearToMobile(EventData.SceneStateRequest(System.currentTimeMillis())))
        showHeader()
    }

    /** The active scene under the title, with the time it has left. */
    private fun showHeader() {
        val active = state?.takeIf { it.active }
        val name = active?.sceneName
        val endTime = active?.endTime
        subtitle = name
        subtitleColor = if (name != null) ScenePurple else null
        subtitleSecondary = when {
            name == null    -> null
            endTime == null -> getString(R.string.loop_status_scene_until_ended)

            else            -> {
                val minutesLeft = ((endTime - System.currentTimeMillis()) / MS_PER_MINUTE).toInt()
                if (minutesLeft > 0) getString(R.string.loop_status_duration_remaining, formatDurationMinutes(this, minutesLeft))
                else getString(R.string.loop_status_scene_ended)
            }
        }
    }

    override fun provideElements(): List<MenuItem> {
        val list = scenes ?: storedScenes(sp).also { scenes = it }
        if (!stateRead) {
            state = storedActiveSceneState(sp)
            stateRead = true
        }
        choices = sceneChoices(state, list, System.currentTimeMillis())
        // A line divides the rows for the active scene, the Ongoing scene and the scenes of the user
        val dividers = dividerRows(choices)
        return choices.mapIndexed { index, choice -> choice.toMenuItem(dividerAbove = index in dividers) }
    }

    private fun SceneChoice.toMenuItem(dividerAbove: Boolean): MenuItem = when (this) {
        SceneChoice.Change   -> MenuItem(R.drawable.ic_scene_change, getString(R.string.scene_change), key = key)
        SceneChoice.End      -> MenuItem(R.drawable.ic_scene_end, getString(R.string.scene_end), key = key)
        is SceneChoice.Skip  -> MenuItem(R.drawable.ic_scene_skip, getString(R.string.scene_skip), secondaryLabel = target, key = key)

        // In the scene colour, as the phone draws the icon of the Ongoing scene
        SceneChoice.Ongoing  ->
            MenuItem(R.drawable.ic_target_manual, getString(R.string.scene_ongoing), iconTint = ScenePurple.toArgb(), key = key, dividerAbove = dividerAbove)

        is SceneChoice.Start -> MenuItem(R.drawable.ic_scene_purple, entry.title, key = key, dividerAbove = dividerAbove)
    }

    override fun doAction(position: String) {
        val choice = choices.firstOrNull { it.key == position } ?: return
        val command = choice.toCommand()
        val intent =
            if (command == null) Intent(this, SceneChangeActivity::class.java)
            else Intent(this, BackgroundActionActivity::class.java).apply {
                putExtra(DataLayerListenerServiceWear.KEY_ACTION, command.serialize())
                // "To the phone" for each row, also End and Skip: the answer of the phone takes a moment, and
                // without the animation the screen under the picker showed in that time.
                putExtra(DataLayerListenerServiceWear.KEY_MESSAGE, getString(R.string.action_scene_confirmation))
            }
        startActivity(intent)
        finishAfterChoice()
    }

    /** Back on the picker after a choice: the scene state as it is now, and the time left counted again. */
    override fun onShownAgain() {
        rxBus.send(EventWearToMobile(EventData.SceneStateRequest(System.currentTimeMillis())))
        refreshElements()
        showHeader()
    }

    private companion object {

        const val MS_PER_MINUTE = 60_000L
    }
}
