package app.aaps.wear.tile.source

import android.content.Context
import android.content.res.Resources
import androidx.compose.ui.graphics.toArgb
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import app.aaps.wear.interaction.actions.SceneChangeActivity
import app.aaps.wear.interaction.actions.ScenePickerActivity
import app.aaps.wear.interaction.actions.ScenePurple
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Tests for [SceneSource] — the Wear tile source that either shows the buttons of the active scene
 * (End, Skip, Change), or maps its four slots to scenes, the Ongoing scene and the scene picker.
 *
 * All branches are deterministic: a card here has no end or an end long ago, so the clock that
 * "does the scene still run" reads does not matter. Fresh mocks are built here (rather than
 * extending WearTestBase) because only [Context], [Resources] and [SP] stubs are required.
 */
class SceneSourceTest {

    private val aapsLogger = AAPSLoggerTest()
    private val context: Context = mock()
    private val resources: Resources = mock()
    private val sp: SP = mock()

    private val endText = "End scene"
    private val skipText = "Skip"
    private val confirmationText = "Run this scene?"
    private val changeText = "Change"
    private val ongoingText = "Ongoing"
    private val scenesText = "Scenes"

    // In-memory backing store for tile_scene_N slot prefs, so getString/putString/contains behave
    // like real prefs (mirrors the pattern in ActionSourceTest).
    private val store: MutableMap<String, String> = mutableMapOf()

    private lateinit var sceneSource: SceneSource

    private fun sceneListRaw(vararg entries: EventData.SceneList.SceneEntry): String =
        EventData.SceneList(ArrayList(entries.toList())).serialize()

    private fun entry(id: String, title: String, ts: Long = 1_000L) =
        EventData.SceneList.SceneEntry(timeStamp = ts, id = id, title = title)

    /** Stubs the raw scene state read by isSceneActive(). Empty string == no active scene. */
    private fun stubActiveSceneState(raw: String) {
        whenever(sp.getString(eq(R.string.key_active_scene_state), eq(""))).thenReturn(raw)
    }

    /** Stubs the raw scene-list data read by getSceneData(). */
    private fun stubSceneData(raw: String) {
        whenever(sp.getString(eq(R.string.key_scene_data), any())).thenReturn(raw)
    }

    /** Pins tile slot [index] (1-4) to [value] — a scene id, SLOT_NONE, or SLOT_AUTO. */
    private fun stubSlot(index: Int, value: String) {
        store["tile_scene_$index"] = value
    }

    @BeforeEach
    fun setup() {
        whenever(context.resources).thenReturn(resources)
        whenever(resources.getString(R.string.scene_end)).thenReturn(endText)
        whenever(resources.getString(R.string.scene_skip)).thenReturn(skipText)
        whenever(resources.getString(R.string.action_scene_confirmation)).thenReturn(confirmationText)
        whenever(resources.getString(R.string.scene_change)).thenReturn(changeText)
        whenever(resources.getString(R.string.scene_ongoing)).thenReturn(ongoingText)
        whenever(resources.getString(R.string.menu_scenes)).thenReturn(scenesText)

        // sp backed by the in-memory map for String-keyed slot prefs — an unset key falls through
        // to the caller-supplied default (SLOT_AUTO), matching real SharedPreferences behavior.
        // Individual tests override via stubSlot().
        doAnswer { invocation ->
            val key = invocation.getArgument<String>(0)
            val default = invocation.getArgument<String>(1)
            store[key] ?: default
        }.whenever(sp).getString(any<String>(), any<String>())

        // Default: no active scene, empty scene list. Individual tests override as needed.
        stubActiveSceneState("")
        stubSceneData(sceneListRaw())
        sceneSource = SceneSource(context, sp, aapsLogger)
    }

    @Test
    fun activeSceneReturnsSingleEndAction() {
        stubActiveSceneState(EventData.ActiveSceneState(active = true).serialize())
        // Even with scenes stored, the active branch wins and returns only the End action.
        stubSceneData(sceneListRaw(entry("a", "Breakfast"), entry("b", "Lunch")))

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(1)
        val end = actions.single()
        assertThat(end.buttonText).isEqualTo(endText)
        // A phone from before the follow-up fields sends only the flag: no name under the button
        assertThat(end.buttonTextSub).isNull()
        assertThat(end.iconRes).isEqualTo(R.drawable.ic_scene_end)
        assertThat(end.activityClass).isEqualTo(BackgroundActionActivity::class.java.name)
        assertThat(end.action).isEqualTo(EventData.ActionSceneStopPreCheck(triggerChain = false))
        // "To the phone" after the tap, so the tile does not show again while the phone answers
        assertThat(end.message).isEqualTo(confirmationText)
    }

    @Test
    fun activeSceneShowsItsNameUnderEnd() {
        stubActiveSceneState(EventData.ActiveSceneState(active = true, sceneName = "Sleep", endTime = 1_000L).serialize())

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(1)
        assertThat(actions.single().buttonTextSub).isEqualTo("Sleep")
    }

    @Test
    fun activeSceneWithFollowUpOffersSkipBesideEnd() {
        stubActiveSceneState(EventData.ActiveSceneState(active = true, sceneName = "Sleep", endTime = 1_000L, chainTargetName = "Wake up").serialize())

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(2)
        val (end, skip) = actions
        assertThat(end.buttonText).isEqualTo(endText)
        assertThat(end.action).isEqualTo(EventData.ActionSceneStopPreCheck(triggerChain = false))
        assertThat(skip.buttonText).isEqualTo(skipText)
        assertThat(skip.buttonTextSub).isEqualTo("Wake up")
        assertThat(skip.iconRes).isEqualTo(R.drawable.ic_scene_skip)
        assertThat(skip.activityClass).isEqualTo(BackgroundActionActivity::class.java.name)
        assertThat(skip.action).isEqualTo(EventData.ActionSceneStopPreCheck(triggerChain = true))
        assertThat(skip.message).isEqualTo(confirmationText)
    }

    @Test
    fun inactiveSceneMapsEntriesToPreCheckActions() {
        stubActiveSceneState(EventData.ActiveSceneState(active = false).serialize())
        stubSceneData(sceneListRaw(entry("id-1", "Breakfast"), entry("id-2", "Lunch")))

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(2)
        val first = actions[0]
        assertThat(first.buttonText).isEqualTo("Breakfast")
        assertThat(first.iconRes).isEqualTo(R.drawable.ic_scene_purple)
        assertThat(first.activityClass).isEqualTo(BackgroundActionActivity::class.java.name)
        assertThat(first.message).isEqualTo(confirmationText)
        val action = first.action
        assertThat(action).isInstanceOf(EventData.ActionScenePreCheck::class.java)
        action as EventData.ActionScenePreCheck
        assertThat(action.id).isEqualTo("id-1")
        assertThat(action.title).isEqualTo("Breakfast")

        val second = actions[1].action
        assertThat(second).isInstanceOf(EventData.ActionScenePreCheck::class.java)
        second as EventData.ActionScenePreCheck
        assertThat(second.id).isEqualTo("id-2")
        assertThat(second.title).isEqualTo("Lunch")
    }

    @Test
    fun emptyActiveStateTreatedAsInactive() {
        // Empty raw -> isSceneActive() returns false directly, so scenes are mapped.
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("only", "Snack")))

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(1)
        assertThat(actions.single().buttonText).isEqualTo("Snack")
        assertThat(actions.single().iconRes).isEqualTo(R.drawable.ic_scene_purple)
    }

    @Test
    fun malformedActiveStateTreatedAsInactive() {
        // Garbage raw -> deserialize yields Error, runCatching guards -> false -> scenes mapped.
        stubActiveSceneState("this is not valid json {")
        stubSceneData(sceneListRaw(entry("x", "Dinner")))

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(1)
        assertThat(actions.single().buttonText).isEqualTo("Dinner")
    }

    @Test
    fun mapsAtMostFourScenes() {
        stubActiveSceneState("")
        stubSceneData(
            sceneListRaw(
                entry("1", "One"),
                entry("2", "Two"),
                entry("3", "Three"),
                entry("4", "Four"),
                entry("5", "Five"),
                entry("6", "Six"),
            )
        )

        val actions = sceneSource.getSelectedActions()

        assertThat(actions).hasSize(4)
        assertThat(actions.map { it.buttonText }).containsExactly("One", "Two", "Three", "Four").inOrder()
    }

    @Test
    fun explicitSlotPinsSpecificScene() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("1", "One"), entry("2", "Two"), entry("3", "Three")))
        stubSlot(1, "3") // pin slot 1 to "Three" instead of auto order

        val actions = sceneSource.getSelectedActions()

        // Slot 1 = pinned "Three"; slots 2-4 = auto, filling with the remaining unclaimed scenes in order.
        assertThat(actions.map { it.buttonText }).containsExactly("Three", "One", "Two").inOrder()
    }

    @Test
    fun noneSlotStaysEmptyEvenWithScenesAvailable() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("1", "One"), entry("2", "Two")))
        stubSlot(1, SceneSource.SLOT_NONE)

        val actions = sceneSource.getSelectedActions()

        // Slot 1 deliberately empty; slots 2-4 auto-fill from the remaining scenes.
        assertThat(actions.map { it.buttonText }).containsExactly("One", "Two").inOrder()
    }

    @Test
    fun stalePinnedIdIsDroppedGracefully() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("1", "One")))
        stubSlot(1, "deleted-scene-id") // previously pinned scene no longer exists

        val actions = sceneSource.getSelectedActions()

        // Slot 1's stale id resolves to nothing (dropped, not crashed); slot 2 auto-fills with "One".
        assertThat(actions.map { it.buttonText }).containsExactly("One")
    }

    @Test
    fun autoSlotsNeverDuplicateAnExplicitlyPinnedScene() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("1", "One"), entry("2", "Two")))
        stubSlot(3, "1") // pin slot 3 to "One"

        val actions = sceneSource.getSelectedActions()

        // Slots 1-2 auto-fill; "One" is already claimed by slot 3, so only "Two" is left for auto.
        assertThat(actions.map { it.buttonText }).containsExactly("Two", "One").inOrder()
    }

    @Test
    fun noScenesReturnsEmptyList() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw())

        assertThat(sceneSource.getSelectedActions()).isEmpty()
    }

    @Test
    fun getValidForIsNull() {
        assertThat(sceneSource.getValidFor()).isNull()
    }

    @Test
    fun getResourceReferencesContainsEveryDrawableTheTileCanShow() {
        // A drawable missing here renders as a blank button, so the list must name all of them
        val refs = sceneSource.getResourceReferences(resources)

        assertThat(refs).containsExactly(
            R.drawable.ic_scene_purple, R.drawable.ic_scene_end, R.drawable.ic_scene_skip, R.drawable.ic_scene_change, R.drawable.ic_target_manual
        )
    }

    /** The card of a scene that runs: no end, so the clock does not matter. */
    private fun runningCard() = EventData.ActiveSceneState.SceneCard(ongoing = false, endsAt = null, percentage = 80, targetMgdl = 140.0, smb = false, startTargetMgdl = 100.0)

    /** The card with no scene running: where the Ongoing scene starts. */
    private fun ongoingCard() = EventData.ActiveSceneState.SceneCard(ongoing = true, percentage = 100, smb = true, startTargetMgdl = 100.0)

    @Test
    fun runningSceneOffersChangeAfterEnd() {
        stubActiveSceneState(EventData.ActiveSceneState(active = true, sceneName = "Sleep", card = runningCard()).serialize())

        val actions = sceneSource.getSelectedActions()

        assertThat(actions.map { it.buttonText }).containsExactly(endText, changeText).inOrder()
        val change = actions.last()
        assertThat(change.iconRes).isEqualTo(R.drawable.ic_scene_change)
        assertThat(change.activityClass).isEqualTo(SceneChangeActivity::class.java.name)
        // The dialog reads the card itself, and it sends nothing before the wearer confirms
        assertThat(change.action).isNull()
        assertThat(change.message).isNull()
    }

    @Test
    fun runningSceneWithFollowUpOffersEndSkipAndChange() {
        stubActiveSceneState(EventData.ActiveSceneState(active = true, sceneName = "Sleep", chainTargetName = "Wake up", card = runningCard()).serialize())

        assertThat(sceneSource.getSelectedActions().map { it.buttonText }).containsExactly(endText, skipText, changeText).inOrder()
    }

    @Test
    fun endedSceneWithOpenBannerOffersNoChange() {
        // The scene ended a long time ago, but its banner is still open on the phone: it can only be ended
        val ended = runningCard().copy(endsAt = 1_000L)
        stubActiveSceneState(EventData.ActiveSceneState(active = true, sceneName = "Sleep", endTime = 1_000L, card = ended).serialize())

        assertThat(sceneSource.getSelectedActions().map { it.buttonText }).containsExactly(endText)
    }

    @Test
    fun ongoingSlotOpensTheDialog() {
        stubActiveSceneState(EventData.ActiveSceneState(active = false, card = ongoingCard()).serialize())
        stubSceneData(sceneListRaw(entry("1", "One")))
        stubSlot(1, SceneSource.SLOT_ONGOING)

        val actions = sceneSource.getSelectedActions()

        // Slot 1 = Ongoing; slot 2 auto-fills with the scene
        assertThat(actions.map { it.buttonText }).containsExactly(ongoingText, "One").inOrder()
        val ongoing = actions.first()
        assertThat(ongoing.iconRes).isEqualTo(R.drawable.ic_target_manual)
        // In the scene colour, as on the phone
        assertThat(ongoing.iconTint).isEqualTo(ScenePurple.toArgb())
        assertThat(ongoing.activityClass).isEqualTo(SceneChangeActivity::class.java.name)
        assertThat(ongoing.action).isNull()
    }

    @Test
    fun ongoingSlotIsEmptyWithAPhoneThatSendsNoCard() {
        stubActiveSceneState(EventData.ActiveSceneState(active = false).serialize())
        stubSceneData(sceneListRaw(entry("1", "One")))
        stubSlot(1, SceneSource.SLOT_ONGOING)

        assertThat(sceneSource.getSelectedActions().map { it.buttonText }).containsExactly("One")
    }

    @Test
    fun pickerSlotOpensThePickerAndTakesNoScene() {
        stubActiveSceneState("")
        stubSceneData(sceneListRaw(entry("1", "One"), entry("2", "Two")))
        stubSlot(2, SceneSource.SLOT_PICKER)

        val actions = sceneSource.getSelectedActions()

        // "picker" is no scene id: the automatic slots still get both scenes
        assertThat(actions.map { it.buttonText }).containsExactly("One", scenesText, "Two").inOrder()
        val picker = actions[1]
        assertThat(picker.iconRes).isEqualTo(R.drawable.ic_scene_purple)
        assertThat(picker.activityClass).isEqualTo(ScenePickerActivity::class.java.name)
        assertThat(picker.action).isNull()
    }
}
