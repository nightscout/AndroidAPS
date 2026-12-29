package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import app.aaps.core.interfaces.rx.weardata.EventData.ActiveSceneState.SceneCard
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.Kind
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.PresetEntry
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * When the watch knows that a scene runs ([sceneRuns]), and which requests it then sends to the scene picker and
 * not to the phone ([isOwnedByRunningScene]).
 */
class SceneStateTest {

    private val now = 1_000_000L
    private fun card(ongoing: Boolean, endsAt: Long?) = SceneCard(ongoing = ongoing, endsAt = endsAt, percentage = 100, smb = true, startTargetMgdl = 100.0)

    private val hypo = PresetEntry("hypo", "Hypo", "7.0", 45, Kind.HYPO)
    private val bike = PresetEntry("abc", "Bike", "7.8", 90)
    private val presets = listOf(hypo, bike)

    @Test
    fun `a scene with an end later than now runs`() {
        assertThat(EventData.ActiveSceneState(active = true, card = card(ongoing = false, endsAt = now + 1L)).sceneRuns(now)).isTrue()
    }

    @Test
    fun `a scene with no end runs`() {
        assertThat(EventData.ActiveSceneState(active = true, card = card(ongoing = false, endsAt = null)).sceneRuns(now)).isTrue()
    }

    @Test
    fun `a scene whose end has passed does not run, also while it is still active`() {
        assertThat(EventData.ActiveSceneState(active = true, card = card(ongoing = false, endsAt = now)).sceneRuns(now)).isFalse()
    }

    @Test
    fun `the card of the ongoing scene means that no scene runs`() {
        assertThat(EventData.ActiveSceneState(active = false, card = card(ongoing = true, endsAt = null)).sceneRuns(now)).isFalse()
    }

    /** An older phone: the watch must send the request, and the phone answers as before */
    @Test
    fun `a phone that sends no card never says that a scene runs`() {
        assertThat(EventData.ActiveSceneState(active = true, sceneName = "Sport").sceneRuns(now)).isFalse()
    }

    @Test
    fun `the running scene owns the profile switch`() {
        assertThat(EventData.ActionProfileSwitchSendInitialData(1L).isOwnedByRunningScene(presets, tempTargetFromScene = false)).isTrue()
    }

    @Test
    fun `the running scene owns a temp target that is not hypo`() {
        val owned = listOf(
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_ACTIVITY),
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_EATING),
            ActionTempTargetPreCheck(TempTargetCommand.MANUAL, isMgdl = true, duration = 60, low = 120.0, high = 120.0),
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = "abc"),
            // A preset that is not in the list any more: the phone knows best, but it is no Hypo for the watch
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = "gone")
        )

        owned.forEach { assertThat(it.isOwnedByRunningScene(presets, tempTargetFromScene = false)).isTrue() }
    }

    @Test
    fun `a hypo temp target goes to the phone`() {
        val allowed = listOf(
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_HYPO),
            ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = "hypo")
        )

        allowed.forEach { assertThat(it.isOwnedByRunningScene(presets, tempTargetFromScene = true)).isFalse() }
    }

    @Test
    fun `cancel goes to the scene picker only for a temp target of the scene`() {
        val cancel = ActionTempTargetPreCheck(TempTargetCommand.CANCEL)

        assertThat(cancel.isOwnedByRunningScene(presets, tempTargetFromScene = true)).isTrue()
        // A Hypo temp target on top of the scene: the phone ends it
        assertThat(cancel.isOwnedByRunningScene(presets, tempTargetFromScene = false)).isFalse()
    }

    @Test
    fun `the scene owns nothing else`() {
        val others = listOf(
            EventData.ActionScenePreCheck("id", "title"),
            EventData.ActionSceneStopPreCheck(),
            EventData.ActionQuickWizardPreCheck("guid"),
            EventData.ActionUserActionPreCheck("id", "title"),
            EventData.RunningModeSelected(timeStamp = 1L, index = 0)
        )

        others.forEach { assertThat(it.isOwnedByRunningScene(presets, tempTargetFromScene = true)).isFalse() }
    }
}
