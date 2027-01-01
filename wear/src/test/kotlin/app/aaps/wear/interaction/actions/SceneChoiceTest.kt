package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActiveSceneState.SceneCard
import app.aaps.core.interfaces.rx.weardata.EventData.SceneList.SceneEntry
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The rows of the scene picker ([sceneChoices]) and what each row sends ([toCommand]). */
class SceneChoiceTest {

    private val now = 1_000_000L
    private val sleep = SceneEntry(timeStamp = 0L, id = "sleep", title = "Sleep")
    private val sport = SceneEntry(timeStamp = 0L, id = "sport", title = "Sport")

    private fun runningCard(endsAt: Long? = now + 60_000L) = SceneCard(ongoing = false, endsAt = endsAt, percentage = 80, targetMgdl = 140.0, smb = false, startTargetMgdl = 100.0)
    private val ongoingCard = SceneCard(ongoing = true, percentage = 100, smb = true, startTargetMgdl = 100.0)

    @Test
    fun `with no scene running the ongoing scene is first and the scenes keep the order of the phone`() {
        val state = EventData.ActiveSceneState(active = false, card = ongoingCard)

        assertThat(sceneChoices(state, listOf(sleep, sport), now)).containsExactly(
            SceneChoice.Ongoing,
            SceneChoice.Start(sleep),
            SceneChoice.Start(sport)
        ).inOrder()
    }

    @Test
    fun `a running scene has change and end, and the scenes are still there`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", endTime = now + 60_000L, card = runningCard())

        assertThat(sceneChoices(state, listOf(sleep, sport), now)).containsExactly(
            SceneChoice.Change,
            SceneChoice.End,
            SceneChoice.Start(sleep),
            SceneChoice.Start(sport)
        ).inOrder()
    }

    @Test
    fun `a running scene with a follow-up has skip after end`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", chainTargetName = "Sleep", card = runningCard(endsAt = null))

        assertThat(sceneChoices(state, listOf(sleep), now)).containsExactly(
            SceneChoice.Change,
            SceneChoice.End,
            SceneChoice.Skip("Sleep"),
            SceneChoice.Start(sleep)
        ).inOrder()
    }

    /** The scene ended, its banner is still open on the phone: the phone already sends the card of the Ongoing scene */
    @Test
    fun `an ended scene can be ended but not changed, and the ongoing scene can start`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", endTime = now - 60_000L, card = ongoingCard)

        assertThat(sceneChoices(state, listOf(sleep), now)).containsExactly(
            SceneChoice.End,
            SceneChoice.Ongoing,
            SceneChoice.Start(sleep)
        ).inOrder()
    }

    /** The watch still has the card of a scene whose end has passed: neither Change nor Ongoing before the new card */
    @Test
    fun `a card of a scene whose end has passed gives no change and no ongoing scene`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", endTime = now - 1L, card = runningCard(endsAt = now - 1L))

        assertThat(sceneChoices(state, emptyList(), now)).containsExactly(SceneChoice.End)
    }

    @Test
    fun `a phone that sends no card gives no change and no ongoing scene`() {
        val active = EventData.ActiveSceneState(active = true, sceneName = "Sport")
        val none = EventData.ActiveSceneState(active = false)

        assertThat(sceneChoices(active, listOf(sleep), now)).containsExactly(SceneChoice.End, SceneChoice.Start(sleep)).inOrder()
        assertThat(sceneChoices(none, listOf(sleep), now)).containsExactly(SceneChoice.Start(sleep))
    }

    @Test
    fun `without a state from the phone only the scenes show`() {
        assertThat(sceneChoices(null, listOf(sleep, sport), now)).containsExactly(SceneChoice.Start(sleep), SceneChoice.Start(sport)).inOrder()
    }

    @Test
    fun `each row has its own key also when two scenes have the same name`() {
        val sameName = sleep.copy(id = "sleep2")
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", chainTargetName = "Sleep", card = runningCard())

        assertThat(sceneChoices(state, listOf(sleep, sameName), now).map { it.key }).containsNoDuplicates()
    }

    @Test
    fun `a line is above the first scene of the user, under the rows of the running scene`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", chainTargetName = "Sleep", card = runningCard())
        val choices = sceneChoices(state, listOf(sleep, sport), now)

        // Change, End, Skip, then the scenes
        assertThat(dividerRows(choices)).containsExactly(3)
        assertThat(choices[3]).isEqualTo(SceneChoice.Start(sleep))
    }

    @Test
    fun `a line is between the ongoing scene and the scenes of the user`() {
        val state = EventData.ActiveSceneState(active = false, card = ongoingCard)
        val choices = sceneChoices(state, listOf(sleep, sport), now)

        // Ongoing, then the scenes
        assertThat(dividerRows(choices)).containsExactly(1)
        assertThat(choices[1]).isEqualTo(SceneChoice.Start(sleep))
    }

    /** The scene ended and its banner is open: End, the Ongoing scene, the scenes - three groups, two lines */
    @Test
    fun `a line is above the ongoing scene after end, and one more above the scenes of the user`() {
        val state = EventData.ActiveSceneState(active = true, sceneName = "Sport", endTime = now - 60_000L, card = ongoingCard)
        val choices = sceneChoices(state, listOf(sleep), now)

        assertThat(choices).containsExactly(SceneChoice.End, SceneChoice.Ongoing, SceneChoice.Start(sleep)).inOrder()
        assertThat(dividerRows(choices)).containsExactly(1, 2)
    }

    @Test
    fun `no line when the user has made no scene`() {
        val ongoingOnly = EventData.ActiveSceneState(active = false, card = ongoingCard)
        val runningOnly = EventData.ActiveSceneState(active = true, sceneName = "Sport", card = runningCard())

        assertThat(dividerRows(sceneChoices(ongoingOnly, emptyList(), now))).isEmpty()
        assertThat(dividerRows(sceneChoices(runningOnly, emptyList(), now))).isEmpty()
    }

    /** A phone that sends no card: only the scenes, one group */
    @Test
    fun `no line when the list has only the scenes of the user`() {
        val state = EventData.ActiveSceneState(active = false)

        assertThat(dividerRows(sceneChoices(state, listOf(sleep, sport), now))).isEmpty()
    }

    @Test
    fun `end, skip and a scene send their command, change and ongoing open the dialog`() {
        assertThat(SceneChoice.End.toCommand()).isEqualTo(EventData.ActionSceneStopPreCheck(triggerChain = false))
        assertThat(SceneChoice.Skip("Sleep").toCommand()).isEqualTo(EventData.ActionSceneStopPreCheck(triggerChain = true))
        assertThat(SceneChoice.Start(sleep).toCommand()).isEqualTo(EventData.ActionScenePreCheck("sleep", "Sleep"))
        assertThat(SceneChoice.Change.toCommand()).isNull()
        assertThat(SceneChoice.Ongoing.toCommand()).isNull()
    }
}
